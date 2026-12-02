package com.supermartijn642.moddev.gradle;

/**
 * Compares Minecraft versions like '1.12.2', '1.21.4' and '26.1'.
 */
public final class MinecraftVersion {

    public static int compare(String a, String b){
        String[] partsA = a.split("\\."), partsB = b.split("\\.");
        for(int i = 0; i < Math.max(partsA.length, partsB.length); i++){
            int partA = i < partsA.length ? number(partsA[i]) : 0;
            int partB = i < partsB.length ? number(partsB[i]) : 0;
            if(partA != partB)
                return Integer.compare(partA, partB);
        }
        return 0;
    }

    public static boolean atLeast(String version, String minimum){
        return compare(version, minimum) >= 0;
    }

    private static int number(String part){
        int end = 0;
        while(end < part.length() && Character.isDigit(part.charAt(end)))
            end++;
        return end == 0 ? 0 : Integer.parseInt(part.substring(0, end));
    }
}
