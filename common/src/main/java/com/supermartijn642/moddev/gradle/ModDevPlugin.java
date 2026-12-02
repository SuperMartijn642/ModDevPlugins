package com.supermartijn642.moddev.gradle;

import me.modmuss50.mpp.ModPublishExtension;
import me.modmuss50.mpp.ReleaseType;
import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.artifacts.dsl.RepositoryHandler;
import org.gradle.api.file.RegularFile;
import org.gradle.api.plugins.BasePluginExtension;
import org.gradle.api.plugins.JavaPluginExtension;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.compile.JavaCompile;
import org.gradle.jvm.toolchain.JavaLanguageVersion;
import org.gradle.language.jvm.tasks.ProcessResources;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The parts every loader shares: version and names, Java, repositories, resources, a build folder per branch and
 * publishing. Each loader's plugin adds its toolchain on top. Anything a mod sets in its own build.gradle wins, since
 * that runs after the plugin.
 */
public abstract class ModDevPlugin implements Plugin<Project> {

    /**
     * Mods that only Core Lib may depend on through CurseForge, because CurseForge shows one relations tab for all
     * versions of a mod.
     */
    private static final Set<String> CURSEFORGE_NEVER = Set.of("mixinbooter", "mixin-booter", "mixinbootstrap");
    private static final Pattern NON_NUMERIC = Pattern.compile("[^.0-9]");

    /**
     * Name of the loader in versions and folders, e.g. 'neoforge'.
     */
    protected abstract String loader();

    /**
     * Name of the loader for players, e.g. 'NeoForge'.
     */
    protected abstract String loaderName();

    /**
     * Resources in which properties are expanded, next to the mixin config and pack.mcmeta.
     */
    protected abstract List<String> metadataFiles();

    /**
     * Applies and configures the loader's toolchain.
     */
    protected abstract void applyToolchain(Project project, ModProperties properties);

    /**
     * Name of the task that runs the data generators.
     */
    protected abstract String dataRunTask(ModProperties properties);

    /**
     * The jar that gets published.
     */
    protected abstract Provider<RegularFile> releaseJar(Project project);

    @Override
    public void apply(Project project){
        ModProperties properties = ModProperties.load(project);
        String minecraftVersion = properties.get("minecraft_version");

        // A build folder per branch, so switching branches never mixes their outputs
        project.getLayout().getBuildDirectory().set(project.getLayout().getProjectDirectory().dir("build/" + this.loader() + "-" + minecraftVersion));

        project.getPluginManager().apply("java-library");
        project.getPluginManager().apply("idea");

        project.setVersion(properties.get("mod_version") + "-" + this.loader() + "-" + properties.get("minecraft_suffix"));
        project.setGroup(properties.get("maven_group"));
        project.getExtensions().getByType(BasePluginExtension.class).getArchivesName().set(properties.get("mod_id"));

        JavaPluginExtension java = project.getExtensions().getByType(JavaPluginExtension.class);
        java.getToolchain().getLanguageVersion().set(JavaLanguageVersion.of(properties.get("java_target")));
        project.getTasks().withType(JavaCompile.class).configureEach(task -> {
            task.getOptions().setEncoding("UTF-8");
            // Keep parameter names when compiling
            task.getOptions().getCompilerArgs().add("-parameters");
        });

        this.addRepositories(project);

        project.getExtensions().getByType(SourceSetContainer.class).getByName("main").getResources().srcDir("src/generated/resources");
        project.getTasks().withType(ProcessResources.class).configureEach(task -> this.configureResources(task, properties));

        this.applyToolchain(project, properties);

        project.getTasks().register("generateData", task -> {
            task.setGroup("mod-dev");
            task.setDescription("Runs the data generators");
            task.dependsOn(this.dataRunTask(properties));
        });

        this.configurePublishing(project, properties);
    }

    protected void addRepositories(Project project){
        RepositoryHandler repositories = project.getRepositories();
        if(new File(project.getProjectDir(), "libs").isDirectory())
            repositories.flatDir(repository -> repository.dirs("libs"));
        this.exclusive(repositories, "https://www.cursemaven.com", "curse.maven");
        this.exclusive(repositories, "https://api.modrinth.com/maven", "maven.modrinth");
        this.exclusive(repositories, "https://repo.spongepowered.org/maven", "org.spongepowered");
    }

    protected void exclusive(RepositoryHandler repositories, String url, String group){
        repositories.exclusiveContent(content -> {
            content.forRepository(() -> repositories.maven(repository -> repository.setUrl(url)));
            content.filter(filter -> filter.includeGroup(group));
        });
    }

    /**
     * The strings that get expanded into resources: the mod's gradle.properties plus the version, with a '+' before
     * any letters in mod_version (1.4.12b becomes 1.4.12+b) for the loaders' version parsers.
     */
    protected Map<String,String> expandedProperties(Project project, ModProperties properties){
        Map<String,String> values = new HashMap<>(properties.all());
        String modVersion = properties.get("mod_version");
        Matcher matcher = NON_NUMERIC.matcher(modVersion);
        if(matcher.find())
            values.put("mod_version", modVersion.substring(0, matcher.start()) + "+" + modVersion.substring(matcher.start()));
        values.put("version", project.getVersion().toString());
        return values;
    }

    protected void configureResources(ProcessResources task, ModProperties properties){
        Map<String,String> values = this.expandedProperties(task.getProject(), properties);
        // Every expanded value is an input, so changing any property reruns the task
        task.getInputs().properties(values);
        List<String> expanded = new ArrayList<>(this.metadataFiles());
        expanded.add("modid.mixins.json");
        expanded.add("pack.mcmeta");
        task.filesMatching(expanded, file -> file.expand(values));
        task.exclude("**/*.pdn");
        String modId = properties.get("mod_id");
        task.rename("^modid.mixins.json$", modId + ".mixins.json");
        task.rename("^icon.png$", modId + ".png");
    }

    protected void configurePublishing(Project project, ModProperties properties){
        project.getPluginManager().apply("me.modmuss50.mod-publish-plugin");
        ModPublishExtension publishing = project.getExtensions().getByType(ModPublishExtension.class);
        String modName = properties.get("mod_name"), modVersion = properties.get("mod_version");
        String gameVersion = properties.get("minecraft_suffix").substring(2);
        publishing.getFile().set(this.releaseJar(project));
        publishing.getDisplayName().set(modName + " " + modVersion + " for " + this.loaderName() + " " + gameVersion);
        publishing.getVersion().set(project.getVersion().toString());
        publishing.getType().set(ReleaseType.of(properties.get("publishing_release_type", "stable").toUpperCase(Locale.ROOT)));
        publishing.getChangelog().set(project.getProviders().fileContents(project.getLayout().getProjectDirectory().file("changelog.md")).getAsText());
        publishing.getModLoaders().add(this.loader());
        publishing.getMaxRetries().set(2);
        List<String> gameVersions = properties.list("publishing_game_versions");

        if(properties.has("curseforge_project_id")){
            publishing.curseforge(curseforge -> {
                curseforge.getAccessToken().set(project.getProviders().environmentVariable("CURSEFORGE_TOKEN"));
                curseforge.getProjectId().set(properties.get("curseforge_project_id"));
                properties.list("curseforge_required_dependency_ids").stream().filter(id -> !CURSEFORGE_NEVER.contains(id)).forEach(curseforge::requires);
                properties.list("curseforge_optional_dependency_ids").stream().filter(id -> !CURSEFORGE_NEVER.contains(id)).forEach(curseforge::optional);
                curseforge.getMinecraftVersions().addAll(gameVersions);
                curseforge.getClientRequired().set(true);
                curseforge.getServerRequired().set(true);
            });
        }

        if(properties.has("modrinth_project_id")){
            publishing.modrinth(modrinth -> {
                modrinth.getAccessToken().set(project.getProviders().environmentVariable("MODRINTH_TOKEN"));
                modrinth.getProjectId().set(properties.get("modrinth_project_id"));
                modrinth.getDisplayName().set(modName + " " + modVersion);
                properties.list("modrinth_required_dependency_ids").forEach(modrinth::requires);
                properties.list("modrinth_optional_dependency_ids").forEach(modrinth::optional);
                modrinth.getMinecraftVersions().addAll(gameVersions);
            });
        }

        project.getTasks().named("publishMods", task -> task.setGroup("other"));
        project.getTasks().register("publishAll", task -> {
            task.setGroup("publishing");
            task.setDescription("Publishes the mod to CurseForge and Modrinth");
            task.dependsOn("publishMods");
        });
    }
}
