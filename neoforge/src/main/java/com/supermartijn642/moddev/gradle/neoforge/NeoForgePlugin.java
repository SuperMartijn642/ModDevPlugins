package com.supermartijn642.moddev.gradle.neoforge;

import com.supermartijn642.moddev.gradle.MinecraftVersion;
import com.supermartijn642.moddev.gradle.ModDevPlugin;
import com.supermartijn642.moddev.gradle.ModProperties;
import net.neoforged.moddevgradle.dsl.NeoForgeExtension;
import org.gradle.api.Project;
import org.gradle.api.file.RegularFile;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.jvm.tasks.Jar;

import java.util.List;

/**
 * NeoForge 1.20.4 and newer with ModDevGradle. NeoForge ships Mixin and MixinExtras and runs on Mojang names in
 * production since 20.2 (NeoForge's own 20.4 jar and access transformer use Mojang names, NeoGradle 7 never
 * reobfuscated), so the plain jar is the release jar and no refmap is needed. The access transformer at
 * META-INF/accesstransformer.cfg is picked up by ModDevGradle.
 */
public class NeoForgePlugin extends ModDevPlugin {

    @Override
    protected String loader(){
        return "neoforge";
    }

    @Override
    protected String loaderName(){
        return "NeoForge";
    }

    @Override
    protected List<String> metadataFiles(){
        return List.of("META-INF/neoforge.mods.toml", "META-INF/mods.toml");
    }

    /**
     * NeoForge splits the data run into client and server data from 1.21.4.
     */
    private static boolean splitDataRuns(ModProperties properties){
        return MinecraftVersion.atLeast(properties.get("minecraft_version"), "1.21.4");
    }

    @Override
    protected void applyToolchain(Project project, ModProperties properties){
        project.getPluginManager().apply("net.neoforged.moddev");
        NeoForgeExtension neoForge = project.getExtensions().getByType(NeoForgeExtension.class);
        neoForge.setVersion(properties.get("neoforge_version"));
        neoForge.getValidateAccessTransformers().set(true);

        String modId = properties.get("mod_id");
        neoForge.getRuns().configureEach(run -> run.systemProperty("forge.logging.markers", "REGISTRIES"));
        neoForge.getRuns().create("client", run -> run.client());
        neoForge.getRuns().create("server", run -> {
            run.server();
            run.programArgument("-nogui");
        });
        neoForge.getRuns().create(splitDataRuns(properties) ? "clientData" : "data", run -> {
            if(splitDataRuns(properties))
                run.clientData();
            else
                run.data();
            run.getProgramArguments().addAll("--mod", modId, "--all",
                "--output", project.file("src/generated/resources").getAbsolutePath(),
                "--existing", project.file("src/main/resources").getAbsolutePath());
        });

        neoForge.getMods().create(modId, mod -> mod.sourceSet(project.getExtensions().getByType(SourceSetContainer.class).getByName("main")));
    }

    @Override
    protected String dataRunTask(ModProperties properties){
        return splitDataRuns(properties) ? "runClientData" : "runData";
    }

    @Override
    protected Provider<RegularFile> releaseJar(Project project){
        return project.getTasks().named("jar", Jar.class).flatMap(Jar::getArchiveFile);
    }
}
