package com.supermartijn642.moddev.gradle.forge;

import net.minecraftforge.renamer.gradle.RenameJar;
import org.gradle.api.Action;
import org.gradle.api.DefaultTask;
import org.gradle.api.Task;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.tasks.CacheableTask;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Copies a dependency jar for the Renamer without its signature files, since the renamed classes no longer match them,
 * and with a mods.toml that lists no access transformers under another name, see {@link RestoreModsToml}.
 */
@CacheableTask
public abstract class CleanDependencyJar extends DefaultTask {

    private static final List<String> SIGNATURE_EXTENSIONS = List.of(".sf", ".rsa", ".dsa", ".ec");
    private static final String MODS_TOML = "META-INF/mods.toml";
    private static final String HIDDEN_MODS_TOML = "META-INF/mods.toml.renaming";

    @InputFile
    @PathSensitive(PathSensitivity.NONE)
    public abstract RegularFileProperty getInput();

    @OutputFile
    public abstract RegularFileProperty getOutput();

    @TaskAction
    public void clean() throws IOException{
        File output = this.getOutput().get().getAsFile();
        Files.createDirectories(output.getParentFile().toPath());
        try(ZipInputStream input = new ZipInputStream(Files.newInputStream(this.getInput().get().getAsFile().toPath()));
            ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(output.toPath()))){
            ZipEntry entry;
            while((entry = input.getNextEntry()) != null){
                if(isSignature(entry.getName()))
                    continue;
                byte[] data = input.readAllBytes();
                // The Renamer only reads access transformer paths from mods.toml, and its parser fails on some valid files
                boolean hideModsToml = entry.getName().equals(MODS_TOML) && !new String(data, StandardCharsets.UTF_8).contains("accessTransformers");
                ZipEntry copy = new ZipEntry(hideModsToml ? HIDDEN_MODS_TOML : entry.getName());
                copy.setTime(entry.getTime());
                zip.putNextEntry(copy);
                zip.write(data);
                zip.closeEntry();
            }
        }
    }

    /**
     * Puts back the mods.toml that {@link CleanDependencyJar} kept away from the Renamer.
     */
    public static class RestoreModsToml implements Action<Task> {

        @Override
        public void execute(Task task){
            File jar = ((RenameJar)task).getOutput().get().getAsFile();
            try(FileSystem zip = FileSystems.newFileSystem(jar.toPath())){
                Path hidden = zip.getPath(HIDDEN_MODS_TOML);
                if(Files.exists(hidden))
                    Files.move(hidden, zip.getPath(MODS_TOML));
            }catch(IOException e){
                throw new UncheckedIOException(e);
            }
        }
    }

    private static boolean isSignature(String name){
        if(!name.startsWith("META-INF/") || name.indexOf('/', "META-INF/".length()) >= 0)
            return false;
        String lowerCase = name.toLowerCase(Locale.ROOT);
        return SIGNATURE_EXTENSIONS.stream().anyMatch(lowerCase::endsWith);
    }

}
