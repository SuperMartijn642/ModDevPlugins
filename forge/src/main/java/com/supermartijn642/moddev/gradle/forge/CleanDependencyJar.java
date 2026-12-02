package com.supermartijn642.moddev.gradle.forge;

import org.gradle.api.DefaultTask;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.tasks.CacheableTask;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Copies a dependency jar for the Renamer without its signature files, since the renamed classes no longer match them.
 */
@CacheableTask
public abstract class CleanDependencyJar extends DefaultTask {

    private static final List<String> SIGNATURE_EXTENSIONS = List.of(".sf", ".rsa", ".dsa", ".ec");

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
                ZipEntry copy = new ZipEntry(entry.getName());
                copy.setTime(entry.getTime());
                zip.putNextEntry(copy);
                copy(input, zip);
                zip.closeEntry();
            }
        }
    }

    private static boolean isSignature(String name){
        if(!name.startsWith("META-INF/") || name.indexOf('/', "META-INF/".length()) >= 0)
            return false;
        String lowerCase = name.toLowerCase(Locale.ROOT);
        return SIGNATURE_EXTENSIONS.stream().anyMatch(lowerCase::endsWith);
    }

    private static void copy(InputStream input, OutputStream output) throws IOException{
        byte[] buffer = new byte[8192];
        int read;
        while((read = input.read(buffer)) > 0)
            output.write(buffer, 0, read);
    }
}
