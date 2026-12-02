package com.supermartijn642.moddev.gradle.legacyforge;

import com.supermartijn642.moddev.gradle.MinecraftVersion;
import com.supermartijn642.moddev.gradle.ModDevPlugin;
import com.supermartijn642.moddev.gradle.ModProperties;
import groovy.json.JsonSlurper;
import net.neoforged.moddevgradle.legacyforge.dsl.LegacyForgeExtension;
import net.neoforged.moddevgradle.legacyforge.dsl.MixinExtension;
import org.gradle.api.Project;
import org.gradle.api.artifacts.dsl.DependencyHandler;
import org.gradle.api.file.RegularFile;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.jvm.tasks.Jar;
import org.gradle.language.jvm.tasks.ProcessResources;

import java.io.File;
import java.util.List;
import java.util.Map;

public class LegacyForgePlugin extends ModDevPlugin {

    private static final String MIXIN_VERSION = "0.8.5";
    private static final String MIXIN_EXTRAS_VERSION = "0.4.1";
    private static final String DATA_RESOURCES_TASK = "prepareDataResources";
    private static final String MIXINS_FILE = "src/main/resources/modid.mixins.json";
    private static final List<String> MIXIN_LISTS = List.of("mixins", "client", "server");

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

    @Override
    protected void applyToolchain(Project project, ModProperties properties){
        project.getPluginManager().apply("net.neoforged.moddev.legacyforge");
        LegacyForgeExtension forge = project.getExtensions().getByType(LegacyForgeExtension.class);
        forge.setVersion(properties.get("minecraft_version") + "-" + properties.get("forge_version"));
        forge.getValidateAccessTransformers().set(true);

        SourceSet main = project.getExtensions().getByType(SourceSetContainer.class).getByName("main");
        String modId = properties.get("mod_id");
        this.registerDataResources(project);
        Map<String,String> systemProperties = this.runSystemProperties(project, properties);
        forge.getRuns().configureEach(run -> {
            run.systemProperty("forge.logging.markers", "REGISTRIES");
            systemProperties.forEach(run::systemProperty);
        });
        forge.getRuns().create("client", run -> {
            run.client();
            run.getIdeName().set("Forge Client");
        });
        forge.getRuns().create("server", run -> {
            run.server();
            run.programArgument("-nogui");
            run.getIdeName().set("Forge Server");
        });
        forge.getRuns().create("data", run -> {
            run.data();
            run.getIdeName().set("Forge Data");
            run.getProgramArguments().addAll("--mod", modId, "--all",
                "--output", project.file("src/generated/resources").getAbsolutePath(),
                "--existing", project.getLayout().getBuildDirectory().dir("data_resources").get().getAsFile().getAbsolutePath());
            properties.list("datagen_existing_mods").forEach(mod -> run.getProgramArguments().addAll("--existing-mod", mod));
        });
        project.getTasks().named(name -> name.equals("runData")).configureEach(task -> task.dependsOn(DATA_RESOURCES_TASK));

        forge.getMods().create(modId, mod -> mod.sourceSet(main));

        this.configureMixin(project, properties, main);
    }

    private void registerDataResources(Project project){
        project.getTasks().register(DATA_RESOURCES_TASK, ProcessResources.class, task -> {
            task.setDescription("Copies the mod's resources for the data run's existing files");
            task.from(project.file("src/main/resources"));
            task.into(project.getLayout().getBuildDirectory().dir("data_resources"));
        });
    }

    private void configureMixin(Project project, ModProperties properties, SourceSet main){
        String modId = properties.get("mod_id");
        DependencyHandler dependencies = project.getDependencies();
        // Without a mixin the processor writes no refmap mappings, which reobfJar would then miss
        if(listsMixins(new File(project.getProjectDir(), MIXINS_FILE))){
            dependencies.add("annotationProcessor", "org.spongepowered:mixin:" + MIXIN_VERSION + ":processor");
            MixinExtension mixin = project.getExtensions().getByType(MixinExtension.class);
            mixin.add(main, modId + ".mixins.refmap.json");
            String config = modId + ".mixins.json";
            mixin.config(config);
            project.getTasks().named("jar", Jar.class, jar -> jar.getManifest().attributes(Map.of("MixinConfigs", config)));
        }

        if(MinecraftVersion.atLeast(properties.get("minecraft_version"), "1.18.2")){
            String version = properties.get("mixin_extras_version", MIXIN_EXTRAS_VERSION);
            dependencies.add("compileOnly", "io.github.llamalad7:mixinextras-common:" + version);
            dependencies.add("annotationProcessor", "io.github.llamalad7:mixinextras-common:" + version);
            dependencies.add("implementation", "io.github.llamalad7:mixinextras-forge:" + version);
            dependencies.add("jarJar", "io.github.llamalad7:mixinextras-forge:" + version);
        }
    }

    private static boolean listsMixins(File config){
        if(!config.isFile())
            return false;
        Object json = new JsonSlurper().parse(config);
        if(!(json instanceof Map<?,?> map))
            return false;
        return MIXIN_LISTS.stream().map(map::get).anyMatch(list -> list instanceof List<?> mixins && !mixins.isEmpty());
    }

    @Override
    protected String dataRunTask(ModProperties properties){
        return "runData";
    }

    @Override
    protected Provider<RegularFile> releaseJar(Project project){
        return project.getTasks().named("reobfJar", Jar.class).flatMap(Jar::getArchiveFile);
    }
}
