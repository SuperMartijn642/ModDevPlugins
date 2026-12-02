package com.supermartijn642.moddev.gradle.forge;

import com.supermartijn642.moddev.gradle.MinecraftVersion;
import com.supermartijn642.moddev.gradle.ModDevPlugin;
import com.supermartijn642.moddev.gradle.ModProperties;
import net.minecraftforge.gradle.ForgeGradleExtension;
import net.minecraftforge.gradle.MavenizerInstance;
import net.minecraftforge.gradle.MinecraftExtensionForProject;
import net.minecraftforge.gradle.SlimeLauncherOptions;
import net.minecraftforge.jarjar.gradle.JarJarExtension;
import net.minecraftforge.renamer.gradle.ConvertMappings;
import net.minecraftforge.renamer.gradle.RenameJar;
import net.minecraftforge.renamer.gradle.RenamerExtension;
import org.gradle.api.Action;
import org.gradle.api.Project;
import org.gradle.api.Task;
import org.gradle.api.artifacts.Configuration;
import org.gradle.api.artifacts.Dependency;
import org.gradle.api.artifacts.ExternalModuleDependency;
import org.gradle.api.artifacts.ModuleDependency;
import org.gradle.api.artifacts.dsl.DependencyHandler;
import org.gradle.api.artifacts.dsl.RepositoryHandler;
import org.gradle.api.file.Directory;
import org.gradle.api.file.RegularFile;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.api.tasks.bundling.AbstractArchiveTask;
import org.gradle.api.tasks.bundling.Jar;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class ForgePlugin extends ModDevPlugin {

    private static final String MIXINS_FILE = "src/main/resources/modid.mixins.json";
    private static final String ACCESS_TRANSFORMER_FILE = "src/main/resources/META-INF/accesstransformer.cfg";
    private static final List<String> MOD_CONFIGURATIONS = List.of("implementation", "compileOnly", "runtimeOnly", "api");
    private static final String LWJGL_VERSION = "3.2.2";
    private static final List<String> LWJGL_MODULES = List.of("lwjgl", "lwjgl-jemalloc", "lwjgl-openal", "lwjgl-opengl", "lwjgl-glfw", "lwjgl-stb");

    private int cleanedDependencies = 0;

    @Override
    protected String loader(){
        return "forge";
    }

    @Override
    protected String loaderName(){
        return "Forge";
    }

    @Override
    protected List<String> metadataFiles(){
        return List.of("META-INF/mods.toml");
    }

    private static boolean obfuscated(ModProperties properties){
        return !MinecraftVersion.atLeast(properties.get("minecraft_version"), "1.20.5");
    }

    private static boolean mapped(ModProperties properties){
        return !MinecraftVersion.atLeast(properties.get("minecraft_version"), "26");
    }

    private static boolean shipsMixin(ModProperties properties){
        return MinecraftVersion.atLeast(properties.get("minecraft_version"), "1.15");
    }

    private static boolean bundlesMixinExtras(ModProperties properties){
        String minecraftVersion = properties.get("minecraft_version");
        return MinecraftVersion.atLeast(minecraftVersion, "1.18.2") && !MinecraftVersion.atLeast(minecraftVersion, "1.21.10");
    }

    @Override
    protected void applyToolchain(Project project, ModProperties properties){
        boolean obfuscated = obfuscated(properties);
        project.getPluginManager().apply("net.minecraftforge.gradle");
        if(obfuscated)
            project.getPluginManager().apply("net.minecraftforge.renamer");
        if(bundlesMixinExtras(properties))
            project.getPluginManager().apply("net.minecraftforge.jarjar");

        MinecraftExtensionForProject minecraft = project.getExtensions().getByType(MinecraftExtensionForProject.class);
        ForgeGradleExtension forgeGradle = project.getExtensions().getByType(ForgeGradleExtension.class);
        RepositoryHandler repositories = project.getRepositories();
        minecraft.mavenizer(repositories);
        repositories.maven(forgeGradle.getForgeMaven());
        repositories.maven(forgeGradle.getMinecraftLibsMaven());
        repositories.mavenCentral();

        String minecraftVersion = properties.get("minecraft_version");
        if(mapped(properties))
            minecraft.mappings("official", minecraftVersion);
        File accessTransformer = project.file(ACCESS_TRANSFORMER_FILE);
        if(accessTransformer.isFile())
            minecraft.getAccessTransformers().from(accessTransformer);

        DependencyHandler dependencies = project.getDependencies();
        MavenizerInstance forge = minecraft.dependency("net.minecraftforge:forge:" + minecraftVersion + "-" + properties.get("forge_version"));
        dependencies.addProvider("implementation", forge.asProvider());
        // Mavenizer leaves LWJGL out of the 1.14 to 1.16 dependencies
        if(!MinecraftVersion.atLeast(minecraftVersion, "1.17"))
            this.addLwjgl(dependencies);
        if(!obfuscated){
            // Mojang ships jopt-simple 5, some libraries ask for 6
            ExternalModuleDependency joptSimple = (ExternalModuleDependency)dependencies.create("net.sf.jopt-simple:jopt-simple:5.0.4");
            joptSimple.version(version -> version.strictly("5.0.4"));
            dependencies.add("implementation", joptSimple);
        }
        if(MinecraftVersion.atLeast(minecraftVersion, "26")){
            dependencies.add("annotationProcessor", "net.minecraftforge:eventbus-validator:" + properties.get("eventbus_validator_version", "7.0.1"));
            minecraft.getRuns().configureEach(run -> run.systemProperty("eventbus.api.strictRuntimeChecks", "true"));
        }

        RenamerExtension renamer = obfuscated ? project.getExtensions().getByType(RenamerExtension.class) : null;
        if(renamer != null)
            renamer.mappings(forge.getToSrg());
        this.addModConfigurations(project, renamer);

        this.configureRuns(project, minecraft, properties);
        this.configureMixin(project, minecraft, renamer, properties);
        this.configureReleaseJar(project, renamer, properties);
    }

    private void addLwjgl(DependencyHandler dependencies){
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        String natives = os.contains("win") ? "natives-windows" : os.contains("mac") ? "natives-macos" : "natives-linux";
        for(String module : LWJGL_MODULES){
            dependencies.add("implementation", "org.lwjgl:" + module + ":" + LWJGL_VERSION);
            dependencies.add("runtimeOnly", "org.lwjgl:" + module + ":" + LWJGL_VERSION + ":" + natives);
        }
    }

    private void addModConfigurations(Project project, RenamerExtension renamer){
        for(String target : MOD_CONFIGURATIONS){
            String name = "mod" + Character.toUpperCase(target.charAt(0)) + target.substring(1);
            Configuration configuration = project.getConfigurations().create(name, mod -> {
                mod.setDescription("Mod dependencies for '" + target + "', deobfuscated where needed");
                mod.setCanBeResolved(false);
                mod.setCanBeConsumed(false);
            });
            if(renamer == null){
                project.getConfigurations().getByName(target).extendsFrom(configuration);
                continue;
            }
            configuration.getDependencies().all(dependency -> {
                if(dependency instanceof ExternalModuleDependency module)
                    project.getDependencies().addProvider(target, this.renamedDependency(project, renamer, notation(module)));
                else
                    project.getDependencies().add(target, dependency);
            });
        }
    }

    private Provider<Dependency> renamedDependency(Project project, RenamerExtension renamer, String notation){
        // The Renamer gets a copy without signature files, which the renamed classes would no longer match
        Configuration original = project.getConfigurations().detachedConfiguration(project.getDependencies().create(notation));
        original.setTransitive(false);
        String folder = "moddev/cleanDependencies/" + this.cleanedDependencies;
        TaskProvider<CleanDependencyJar> clean = project.getTasks().register("_clean_dep_" + this.cleanedDependencies++, CleanDependencyJar.class, task -> {
            task.getInput().fileProvider(project.provider(original::getSingleFile));
            task.getOutput().set(project.getLayout().getBuildDirectory().file(project.provider(() -> folder + "/" + original.getSingleFile().getName())));
        });
        return renamer.dependency(notation, rename -> {
            rename.getInput().set(clean.flatMap(CleanDependencyJar::getOutput));
            rename.doLast(new CleanDependencyJar.RestoreModsToml());
        });
    }

    private static String notation(ModuleDependency dependency){
        String notation = dependency.getGroup() + ":" + dependency.getName() + ":" + dependency.getVersion();
        String classifier = dependency.getArtifacts().stream().map(artifact -> artifact.getClassifier()).filter(c -> c != null && !c.isEmpty()).findFirst().orElse(null);
        return classifier == null ? notation : notation + ":" + classifier;
    }

    private void configureRuns(Project project, MinecraftExtensionForProject minecraft, ModProperties properties){
        String modId = properties.get("mod_id");
        SourceSetContainer sourceSets = project.getExtensions().getByType(SourceSetContainer.class);
        if(MinecraftVersion.atLeast(properties.get("minecraft_version"), "1.20.3")){
            // From Forge 49 (ForgeBootstrap) every classpath folder is its own mod, so put classes and resources in one folder
            sourceSets.configureEach(sourceSet -> {
                Provider<Directory> folder = project.getLayout().getBuildDirectory().dir("sourceSets/" + sourceSet.getName());
                sourceSet.getOutput().setResourcesDir(folder);
                sourceSet.getJava().getDestinationDirectory().set(folder);
            });
        }
        SourceSet main = sourceSets.getByName(SourceSet.MAIN_SOURCE_SET_NAME);
        Map<String,String> systemProperties = this.runSystemProperties(project, properties);
        minecraft.getRuns().configureEach(run -> {
            run.getWorkingDir().set(project.getLayout().getProjectDirectory().dir("run"));
            run.systemProperty("forge.logging.markers", "REGISTRIES");
            systemProperties.forEach(run::systemProperty);
            // FG7 only sets MOD_CLASSES when the userdev config asks for it
            run.getMods().create(modId).source(main);
            run.environment(project.provider(() -> Map.of("MOD_CLASSES", modId + "%%" + main.getOutput().getResourcesDir().getAbsolutePath()
                + File.pathSeparator + modId + "%%" + main.getJava().getDestinationDirectory().get().getAsFile().getAbsolutePath())));
        });
        minecraft.getRuns().create("client");
        minecraft.getRuns().create("server", run -> run.args("--nogui"));
        minecraft.getRuns().create("data", run -> {
            run.args("--mod", modId, "--all",
                "--output", project.file("src/generated/resources").getAbsolutePath(),
                "--existing", project.file("src/main/resources").getAbsolutePath());
            properties.list("datagen_existing_mods").forEach(mod -> run.args("--existing-mod", mod));
        });
    }

    private void configureMixin(Project project, MinecraftExtensionForProject minecraft, RenamerExtension renamer, ModProperties properties){
        DependencyHandler dependencies = project.getDependencies();
        String mixinVersion = properties.get("mixin_version", "0.8.5");
        String mixinExtrasVersion = properties.get("mixinextras_version", "0.5.5");
        if(!shipsMixin(properties)){
            ModuleDependency mixin = (ModuleDependency)dependencies.create("org.spongepowered:mixin:" + properties.get("mixin_library_version", "0.8.3-SNAPSHOT"));
            mixin.exclude(Map.of("module", "guava"));
            mixin.exclude(Map.of("module", "commons-io"));
            mixin.exclude(Map.of("module", "gson"));
            dependencies.add("implementation", mixin);
        }
        if(bundlesMixinExtras(properties)){
            dependencies.add("compileOnly", "io.github.llamalad7:mixinextras-common:" + mixinExtrasVersion);
            dependencies.add("runtimeOnly", "io.github.llamalad7:mixinextras-forge:" + mixinExtrasVersion);
            project.getExtensions().getByType(JarJarExtension.class).register();
            dependencies.add("jarJar", "io.github.llamalad7:mixinextras-forge:" + mixinExtrasVersion);
        }

        if(!project.file(MIXINS_FILE).isFile()){
            // Dependencies like Core Lib ship SRG refmaps, which the dev runs still need to remap
            if(renamer != null)
                this.remapDependencyRefmaps(minecraft, renamer);
            return;
        }
        String config = properties.get("mod_id") + ".mixins.json";
        if(renamer != null){
            dependencies.add("annotationProcessor", "org.spongepowered:mixin:" + mixinVersion + ":processor");
            if(bundlesMixinExtras(properties))
                dependencies.add("annotationProcessor", "io.github.llamalad7:mixinextras-common:" + mixinExtrasVersion);
            renamer.enableMixinRefmaps(mixin -> {
                mixin.config(config);
                mixin.getRefMap().set(properties.get("mod_id") + ".mixins.refmap.json");
            });
        }else{
            project.getTasks().named("jar", Jar.class, jar -> jar.getManifest().attributes(Map.of("MixinConfigs", config)));
            minecraft.getRuns().configureEach(run -> run.args("--mixin.config", config));
        }
    }

    private void remapDependencyRefmaps(MinecraftExtensionForProject minecraft, RenamerExtension renamer){
        // The run setup of the renamer's mixin config, without its processor, refmap and MixinConfigs entry
        // Mixin wants SRG -> dev names in the srg format
        TaskProvider<ConvertMappings> devMappings = renamer.convert("formatDevMixinMappings", (Provider<?>)null, "srg", task -> {
            task.map(renamer.getMappings());
            task.getReverse().set(true);
        });
        Provider<Map<String,String>> properties = devMappings.flatMap(ConvertMappings::getOutput).map(file -> Map.of(
            "mixin.env.remapRefMap", "true",
            "mixin.env.refMapRemappingFile", file.getAsFile().getAbsolutePath()
        ));
        minecraft.getRuns().configureEach(run -> run.systemProperties(properties));
    }

    private void configureReleaseJar(Project project, RenamerExtension renamer, ModProperties properties){
        TaskProvider<Jar> jar = project.getTasks().named("jar", Jar.class);
        if(renamer != null || bundlesMixinExtras(properties))
            jar.configure(task -> task.getArchiveClassifier().set("dev"));
        TaskProvider<? extends AbstractArchiveTask> combined = jar;
        if(bundlesMixinExtras(properties)){
            TaskProvider<Jar> jarJar = project.getTasks().named("jarJar", Jar.class);
            jarJar.configure(task -> task.getArchiveClassifier().set(renamer == null ? "" : "dev-all"));
            combined = jarJar;
        }
        if(renamer != null){
            // Reobfuscate to SRG names
            TaskProvider<RenameJar> reobf = renamer.classes(combined, task -> {
                task.getArchiveClassifier().set("");
                task.doLast(new StripParameterNames());
                if(project.file(MIXINS_FILE).isFile())
                    task.mappings(renamer.getMixin().getGeneratedMappings());
            });
            project.getExtensions().getExtraProperties().set("releaseJar", reobf.flatMap(RenameJar::getOutput));
        }else
            project.getExtensions().getExtraProperties().set("releaseJar", combined.flatMap(AbstractArchiveTask::getArchiveFile));
    }

    private static class StripParameterNames implements Action<Task> {

        @Override
        public void execute(Task task){
            File jar = ((RenameJar)task).getOutput().get().getAsFile();
            try(FileSystem zip = FileSystems.newFileSystem(jar.toPath())){
                Files.deleteIfExists(zip.getPath("fernflower_abstract_parameter_names.txt"));
            }catch(IOException e){
                throw new UncheckedIOException(e);
            }
        }
    }

    @Override
    protected String dataRunTask(ModProperties properties){
        return "runData";
    }

    @Override
    @SuppressWarnings("unchecked")
    protected Provider<RegularFile> releaseJar(Project project){
        return (Provider<RegularFile>)project.getExtensions().getExtraProperties().get("releaseJar");
    }
}
