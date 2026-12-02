package com.supermartijn642.moddev.gradle.fabric;

import com.supermartijn642.moddev.gradle.MinecraftVersion;
import com.supermartijn642.moddev.gradle.ModDevPlugin;
import com.supermartijn642.moddev.gradle.ModProperties;
import me.modmuss50.mpp.ModPublishExtension;
import net.fabricmc.loom.api.LoomGradleExtensionAPI;
import net.fabricmc.loom.task.AbstractRunTask;
import org.gradle.api.Project;
import org.gradle.api.file.RegularFile;
import org.gradle.api.plugins.JavaPluginExtension;
import org.gradle.api.provider.Provider;
import org.gradle.jvm.tasks.Jar;
import org.gradle.jvm.toolchain.JavaToolchainService;
import org.gradle.language.jvm.tasks.ProcessResources;

import java.io.File;
import java.util.List;

/**
 * Fabric with Loom. Up to 1.21.11 Minecraft is obfuscated, so Loom remaps the jar to intermediary ('fabric-loom-remap').
 * Loom remaps the mixins' targets in the class files themselves (Fabric-Loom-Mixin-Remap-Type: static, Loom's default
 * since 1.14 and what the mods ship today), so no refmap is generated or needed; a 'refmap' entry in a mixin config
 * only makes Mixin warn. From 26.1 Minecraft ships unobfuscated: no mappings and no remapping ('fabric-loom'). Both
 * plugin ids come from the same Loom artifact. Fabric Loader ships Mixin and MixinExtras, so neither needs a dependency.
 */
public class FabricPlugin extends ModDevPlugin {

    /**
     * Where the access widener may live, in the order they are tried.
     */
    private static final List<String> ACCESS_WIDENERS = List.of("modid.accesswidener", "%s.accesswidener");

    @Override
    protected String loader(){
        return "fabric";
    }

    @Override
    protected String loaderName(){
        return "Fabric";
    }

    @Override
    protected List<String> metadataFiles(){
        return List.of("fabric.mod.json");
    }

    /**
     * Minecraft is obfuscated up to 1.21.11, so the jar gets remapped and mixins need a refmap.
     */
    private static boolean remapped(ModProperties properties){
        return !MinecraftVersion.atLeast(properties.get("minecraft_version"), "26");
    }

    @Override
    protected void applyToolchain(Project project, ModProperties properties){
        boolean remapped = remapped(properties);
        project.getPluginManager().apply(remapped ? "net.fabricmc.fabric-loom-remap" : "net.fabricmc.fabric-loom");
        LoomGradleExtensionAPI loom = project.getExtensions().getByType(LoomGradleExtensionAPI.class);
        String modId = properties.get("mod_id");

        // Minecraft, mappings, Fabric Loader and Fabric API
        String implementation = remapped ? "modImplementation" : "implementation";
        project.getDependencies().add("minecraft", "com.mojang:minecraft:" + properties.get("minecraft_version"));
        if(remapped)
            project.getDependencies().add("mappings", loom.officialMojangMappings());
        project.getDependencies().add(implementation, "net.fabricmc:fabric-loader:" + properties.get("fabric_loader_version"));
        if(properties.has("fabric_api_version"))
            project.getDependencies().add(implementation, "net.fabricmc.fabric-api:fabric-api:" + properties.get("fabric_api_version"));

        File accessWidener = this.accessWidener(project, modId);
        if(accessWidener != null)
            loom.getAccessWidenerPath().set(accessWidener);

        loom.getRuns().named("client", run -> run.getDisplayName().set("Fabric Client"));
        loom.getRuns().named("server", run -> {
            run.getDisplayName().set("Fabric Server");
            run.programArg("-nogui");
        });
        loom.getRuns().register("datagenClient", run -> {
            run.inherit(loom.getRuns().getByName("client"));
            run.getDisplayName().set("Fabric Datagen");
            run.getJvmArguments().addAll(
                "-Dfabric-api.datagen",
                "-Dfabric-api.datagen.modid=" + modId,
                "-Dfabric-api.datagen.output-dir=" + project.file("src/generated/resources").getAbsolutePath(),
                "-Dfabric-api.datagen.manual-dir=" + project.file("src/main/resources").getAbsolutePath()
            );
            run.getGenerateRunConfig().set(true);
            run.getRunDirectory().set(project.getLayout().getBuildDirectory().dir("datagen"));
        });

        // Runs use the mod's own Java, since older Fabric Loaders fail on the Java 25 that runs Gradle
        JavaToolchainService toolchains = project.getExtensions().getByType(JavaToolchainService.class);
        JavaPluginExtension java = project.getExtensions().getByType(JavaPluginExtension.class);
        project.getTasks().withType(AbstractRunTask.class)
            .configureEach(task -> task.getJavaLauncher().set(toolchains.launcherFor(java.getToolchain())));

        java.withSourcesJar();
    }

    private File accessWidener(Project project, String modId){
        for(String name : ACCESS_WIDENERS){
            File file = project.file("src/main/resources/" + String.format(name, modId));
            if(file.isFile())
                return file;
        }
        return null;
    }

    @Override
    protected void configureResources(ProcessResources task, ModProperties properties){
        super.configureResources(task, properties);
        task.rename("^modid.accesswidener$", properties.get("mod_id") + ".accesswidener");
    }

    @Override
    protected void configurePublishing(Project project, ModProperties properties){
        super.configurePublishing(project, properties);
        // Fabric mods also run on Quilt
        project.getExtensions().getByType(ModPublishExtension.class).getModLoaders().add("quilt");
    }

    @Override
    protected String dataRunTask(ModProperties properties){
        return "runDatagenClient";
    }

    @Override
    protected Provider<RegularFile> releaseJar(Project project){
        String task = project.getPluginManager().hasPlugin("net.fabricmc.fabric-loom-remap") ? "remapJar" : "jar";
        return project.getTasks().named(task, Jar.class).flatMap(Jar::getArchiveFile);
    }
}
