package com.supermartijn642.moddev.gradle.forge112;

import com.gtnewhorizons.retrofuturagradle.MinecraftExtension;
import com.gtnewhorizons.retrofuturagradle.mcp.InjectTagsTask;
import com.gtnewhorizons.retrofuturagradle.mcp.JSTTransformerTask;
import com.gtnewhorizons.retrofuturagradle.minecraft.RunMinecraftTask;
import com.gtnewhorizons.retrofuturagradle.modutils.ModUtils;
import com.gtnewhorizons.retrofuturagradle.util.Distribution;
import com.supermartijn642.moddev.gradle.ModDevPlugin;
import com.supermartijn642.moddev.gradle.ModProperties;
import org.gradle.api.GradleException;
import org.gradle.api.Project;
import org.gradle.api.artifacts.Dependency;
import org.gradle.api.artifacts.ModuleDependency;
import org.gradle.api.artifacts.dsl.DependencyHandler;
import org.gradle.api.artifacts.dsl.RepositoryHandler;
import org.gradle.api.file.RegularFile;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.api.tasks.bundling.AbstractArchiveTask;
import org.gradle.language.jvm.tasks.ProcessResources;
import org.gradle.jvm.tasks.Jar;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class Forge112Plugin extends ModDevPlugin {

    private static final String MIXIN_BOOTER_VERSION = "11.18";
    private static final String ACCESS_TRANSFORMER = "src/main/resources/META-INF/accesstransformer.cfg";
    private static final String MIXIN_CONFIG = "src/main/resources/modid.mixins.json";
    private static final String LATE_MIXIN_CONFIG = "modid.mixins-late.json";
    private static final Set<Integer> DATA_RUN_EXIT_CODES = Set.of(0, 1);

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
        return List.of("mcmod.info");
    }

    @Override
    protected void applyToolchain(Project project, ModProperties properties){
        project.getPluginManager().apply("com.gtnewhorizons.retrofuturagradle");
        String modId = properties.get("mod_id");
        File accessTransformer = project.file(ACCESS_TRANSFORMER);
        boolean hasAccessTransformer = accessTransformer.isFile();
        String coreMod = properties.has("coremod_class")
            ? properties.get("mod_package") + "." + properties.get("coremod_package") + "." + properties.get("coremod_class")
            : null;

        MinecraftExtension minecraft = project.getExtensions().getByType(MinecraftExtension.class);
        minecraft.getMcVersion().set(properties.get("minecraft_version"));
        minecraft.getMcpMappingChannel().set(properties.get("mappings_channel"));
        // RetroFuturaGradle appends the Minecraft version itself
        minecraft.getMcpMappingVersion().set(properties.get("mappings_version").split("-")[0]);
        minecraft.getUseDependencyAccessTransformers().set(true);
        minecraft.getUsername().set("Developer");
        minecraft.getExtraRunJvmArguments().add("-Dforge.logging.markers=REGISTRIES");
        this.runSystemProperties(project, properties).forEach((key, value) -> minecraft.getExtraRunJvmArguments().add("-D" + key + "=" + value));

        // Generated Tags class instead of '@mod_id@' tokens
        Map<String,Object> tags = new LinkedHashMap<>();
        properties.all().forEach((key, value) -> tags.put(tagName(key), value));
        minecraft.getInjectedTags().putAll(tags);
        String tagsClass = properties.get("mod_package", properties.get("maven_group") + "." + modId) + ".Tags";
        project.getTasks().named("injectTags", InjectTagsTask.class, task -> task.getOutputClassName().set(tagsClass));

        if(hasAccessTransformer)
            project.getTasks().named("applyJST", JSTTransformerTask.class, task -> task.getAccessTransformerFiles().from(accessTransformer));

        this.addMixin(project, properties);

        project.getTasks().named("jar", Jar.class, jar -> {
            Map<String,String> attributes = new LinkedHashMap<>();
            if(coreMod != null){
                attributes.put("FMLCorePlugin", coreMod);
                attributes.put("FMLCorePluginContainsFMLMod", "true");
                attributes.put("ForceLoadAsMod", "true");
            }
            if(project.file(MIXIN_CONFIG).isFile())
                attributes.put("MixinConfigs", modId + ".mixins.json");
            // FML only applies the access transformer when the manifest names it
            if(hasAccessTransformer)
                attributes.put("FMLAT", accessTransformer.getName());
            jar.getManifest().attributes(attributes);
        });

        this.registerDataRun(project, modId);
    }

    @Override
    protected void configureResources(ProcessResources task, ModProperties properties){
        super.configureResources(task, properties);
        // Late mixin config for MixinBooter's ILateMixinLoader, named by the mod itself rather than the manifest
        Map<String,String> values = this.expandedProperties(task.getProject(), properties);
        task.filesMatching(LATE_MIXIN_CONFIG, file -> file.expand(values));
        task.rename("^" + LATE_MIXIN_CONFIG.replace(".", "\\.") + "$", properties.get("mod_id") + ".mixins-late.json");
    }

    protected void addMixin(Project project, ModProperties properties){
        RepositoryHandler repositories = project.getRepositories();
        repositories.exclusiveContent(content -> {
            content.forRepository(() -> repositories.maven(repository -> repository.setUrl("https://maven.cleanroommc.com")));
            content.filter(filter -> {
                filter.includeGroup("zone.rong");
                filter.includeGroup("com.cleanroommc");
            });
        });
        ModUtils modUtils = project.getExtensions().getByType(ModUtils.class);
        String notation = "zone.rong:mixinbooter:" + properties.get("mixin_booter_version", MIXIN_BOOTER_VERSION);
        Object mixin = modUtils.enableMixins(notation, properties.get("mod_id") + ".mixins.refmap.json");
        DependencyHandler dependencies = project.getDependencies();
        Dependency implementation = dependencies.create(mixin);
        if(implementation instanceof ModuleDependency)
            ((ModuleDependency)implementation).setTransitive(false);
        dependencies.add("implementation", implementation);
        dependencies.add("annotationProcessor", mixin);
    }

    protected void registerDataRun(Project project, String modId){
        TaskProvider<RunMinecraftTask> runClient = project.getTasks().named("runClient", RunMinecraftTask.class);
        String output = project.file("src/generated/resources").getAbsolutePath();
        String existing = project.file("src/main/resources").getAbsolutePath();
        project.getTasks().register("runData", RunMinecraftTask.class, Distribution.CLIENT).configure(task -> {
            task.setup(project);
            task.setGroup("Modded Minecraft");
            task.setDescription("Runs the client with Core Lib's data generators for this mod");
            // Use the client's dependencies without depending on the client run itself
            RunMinecraftTask client = runClient.get();
            task.dependsOn(client.getDependsOn().toArray());
            task.classpath(client.getClasspath());
            task.getMainClass().set("GradleStart");
            task.getUsername().set(project.getExtensions().getByType(MinecraftExtension.class).getUsername());
            task.systemProperty("--generatorModid", modId);
            task.systemProperty("--output", output);
            task.systemProperty("--existing", existing);
            // Core Lib exits with code 1 after running the generators
            task.setIgnoreExitValue(true);
            task.doLast("check exit code", t -> {
                int exitCode = ((RunMinecraftTask)t).getExecutionResult().get().getExitValue();
                if(!DATA_RUN_EXIT_CODES.contains(exitCode))
                    throw new GradleException("Data run failed with exit code " + exitCode + "!");
            });
        });
    }

    private static String tagName(String property){
        String name = property.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9_]", "_");
        return Character.isDigit(name.charAt(0)) ? "_" + name : name;
    }

    @Override
    protected String dataRunTask(ModProperties properties){
        return "runData";
    }

    @Override
    protected Provider<RegularFile> releaseJar(Project project){
        return project.getTasks().named("reobfJar", AbstractArchiveTask.class).flatMap(AbstractArchiveTask::getArchiveFile);
    }
}
