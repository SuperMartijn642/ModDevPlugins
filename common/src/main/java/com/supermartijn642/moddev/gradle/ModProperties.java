package com.supermartijn642.moddev.gradle;

import org.gradle.api.GradleException;
import org.gradle.api.Project;
import org.gradle.api.file.RegularFile;

import java.io.IOException;
import java.io.StringReader;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;

/**
 * The properties from the mod's own gradle.properties file. Only this file is read, so values from the user's
 * ~/.gradle/gradle.properties (tokens etc.) never end up in expanded resources.
 */
public final class ModProperties {

    public static ModProperties load(Project project){
        RegularFile file = project.getRootProject().getLayout().getProjectDirectory().file("gradle.properties");
        String text = project.getProviders().fileContents(file).getAsText().getOrElse("");
        Properties properties = new Properties();
        try{
            properties.load(new StringReader(text));
        }catch(IOException e){
            throw new GradleException("Could not read gradle.properties", e);
        }
        Map<String,String> values = new TreeMap<>();
        properties.stringPropertyNames().forEach(key -> values.put(key, properties.getProperty(key).trim()));
        return new ModProperties(values);
    }

    private final Map<String,String> values;

    private ModProperties(Map<String,String> values){
        this.values = Collections.unmodifiableMap(values);
    }

    public String get(String key){
        String value = this.values.get(key);
        if(value == null || value.isEmpty())
            throw new GradleException("Missing property '" + key + "' in gradle.properties");
        return value;
    }

    public String get(String key, String fallback){
        String value = this.values.get(key);
        return value == null || value.isEmpty() ? fallback : value;
    }

    public boolean has(String key){
        String value = this.values.get(key);
        return value != null && !value.isEmpty();
    }

    /**
     * A space separated list, empty when the property is missing or blank.
     */
    public List<String> list(String key){
        String value = this.values.get(key);
        if(value == null || value.isBlank())
            return Collections.emptyList();
        return Arrays.asList(value.trim().split("\\s+"));
    }

    public Map<String,String> all(){
        return this.values;
    }
}
