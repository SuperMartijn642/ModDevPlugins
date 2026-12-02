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
import org.gradle.jvm.tasks.Jar;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarFile;
import java.util.jar.Manifest;

/**
 * Forge 1.12.2 with RetroFuturaGradle. Mixin and MixinExtras come from MixinBooter, which is on the dev classpath but
 * never bundled. The mixin annotation processor writes an SRG refmap, since the 1.12 runtime uses SRG names. The
 * release jar is the reobfuscated jar. Instead of copying the sources to replace tokens, RetroFuturaGradle generates
 * a Tags class with every property from gradle.properties (mod_id becomes Tags.MOD_ID).
 */
public class Forge112Plugin extends ModDevPlugin {

    /**
     * MixinBooter version unless the mod sets 'mixin_booter_version'.
     */
    private static final String MIXIN_BOOTER_VERSION = "11.18";
    private static final String ACCESS_TRANSFORMER = "src/main/resources/META-INF/accesstransformer.cfg";
    private static final String MIXIN_CONFIG = "src/main/resources/modid.mixins.json";
    /**
     * Exit codes of a data run that finished: Core Lib exits with 1 after its generators ran.
     */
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
        // RetroFuturaGradle appends the Minecraft version itself ('20171003-1.12' becomes '20171003')
        minecraft.getMcpMappingVersion().set(properties.get("mappings_version").split("-")[0]);
        // Other mods' access transformers in dev, for jars that name theirs in the 'FMLAT' manifest attribute
        minecraft.getUseDependencyAccessTransformers().set(true);
        minecraft.getUsername().set("Developer");
        minecraft.getExtraRunJvmArguments().add("-Dforge.logging.markers=REGISTRIES");
        // FML only looks for coremods in the mods folder, so in dev the mod's own and its dependencies' are named
        // (not for runObfClient and runObfServer, which load the reobfuscated jars from a mods folder)
        project.getTasks().withType(RunMinecraftTask.class).matching(task -> !task.getName().contains("Obf")).configureEach(task ->
            task.doFirst("find coremods", t -> {
                RunMinecraftTask run = (RunMinecraftTask)t;
                Set<String> coreMods = new LinkedHashSet<>();
                if(coreMod != null)
                    coreMods.add(coreMod);
                coreMods.addAll(coreModsIn(run.getClasspath()));
                if(!coreMods.isEmpty())
                    run.systemProperty("fml.coreMods.load", String.join(",", coreMods));
            })
        );

        // A generated Tags class replaces the '@mod_id@' tokens in the main class
        Map<String,Object> tags = new LinkedHashMap<>();
        properties.all().forEach((key, value) -> tags.put(tagName(key), value));
        minecraft.getInjectedTags().putAll(tags);
        String tagsClass = properties.get("mod_package", properties.get("maven_group") + "." + modId) + ".Tags";
        project.getTasks().named("injectTags", InjectTagsTask.class, task -> task.getOutputClassName().set(tagsClass));

        // The mod's own access transformer in dev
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
            // FML only applies a mod's access transformer when the manifest names it, also for other mods in dev
            if(hasAccessTransformer)
                attributes.put("FMLAT", accessTransformer.getName());
            jar.getManifest().attributes(attributes);
        });

        this.registerDataRun(project, modId);
    }

    /**
     * Mixin and MixinExtras through MixinBooter, with the annotation processor writing the refmap.
     */
    protected void addMixin(Project project, ModProperties properties){
        RepositoryHandler repositories = project.getRepositories();
        repositories.exclusiveContent(content -> {
            content.forRepository(() -> repositories.maven(repository -> repository.setUrl("https://maven.cleanroommc.com")));
            // MixinBooter and its Mixin fork and MixinExtras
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

    /**
     * Core Lib runs the data generators once the client has loaded when the '--generatorModid' property is set, then
     * exits with code 1.
     */
    protected void registerDataRun(Project project, String modId){
        TaskProvider<RunMinecraftTask> runClient = project.getTasks().named("runClient", RunMinecraftTask.class);
        String output = project.file("src/generated/resources").getAbsolutePath();
        String existing = project.file("src/main/resources").getAbsolutePath();
        project.getTasks().register("runData", RunMinecraftTask.class, Distribution.CLIENT).configure(task -> {
            task.setup(project);
            task.setGroup("Modded Minecraft");
            task.setDescription("Runs the client with Core Lib's data generators for this mod");
            task.dependsOn(runClient.map(client -> client.getDependsOn()));
            task.classpath(runClient.map(client -> client.getClasspath()));
            task.getMainClass().set("GradleStart");
            task.getUsername().set(project.getExtensions().getByType(MinecraftExtension.class).getUsername());
            task.systemProperty("--generatorModid", modId);
            task.systemProperty("--output", output);
            task.systemProperty("--existing", existing);
            task.setIgnoreExitValue(true);
            task.doLast("check exit code", t -> {
                int exitCode = ((RunMinecraftTask)t).getExecutionResult().get().getExitValue();
                if(!DATA_RUN_EXIT_CODES.contains(exitCode))
                    throw new GradleException("The data run failed with exit code " + exitCode);
            });
        });
    }

    /**
     * The 'FMLCorePlugin' manifest entries of the jars on a classpath.
     */
    private static List<String> coreModsIn(Iterable<File> classpath){
        List<String> coreMods = new ArrayList<>();
        for(File file : classpath){
            if(!file.isFile() || !file.getName().endsWith(".jar"))
                continue;
            try(JarFile jar = new JarFile(file)){
                Manifest manifest = jar.getManifest();
                String coreMod = manifest == null ? null : manifest.getMainAttributes().getValue("FMLCorePlugin");
                if(coreMod != null && !coreMod.isBlank())
                    coreMods.add(coreMod.trim());
            }catch(IOException e){
                throw new UncheckedIOException("Could not read " + file, e);
            }
        }
        return coreMods;
    }

    /**
     * 'mod_id' becomes 'MOD_ID'.
     */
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
