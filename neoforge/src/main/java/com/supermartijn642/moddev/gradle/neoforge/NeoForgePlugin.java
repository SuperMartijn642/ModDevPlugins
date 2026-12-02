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
import java.util.Map;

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
        Map<String,String> systemProperties = this.runSystemProperties(project, properties);
        neoForge.getRuns().configureEach(run -> {
            run.systemProperty("forge.logging.markers", "REGISTRIES");
            systemProperties.forEach(run::systemProperty);
        });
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
            properties.list("datagen_existing_mods").forEach(mod -> run.getProgramArguments().addAll("--existing-mod", mod));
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
