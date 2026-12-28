package com.gtnewhorizons.marionettenh.cli.launch;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** The JDKs Gradle has downloaded, wherever in its folder each one's home really is. */
public final class Jdks {

    private Jdks() {}

    public static File folder() {
        return new File(System.getProperty("user.home"), ".gradle/jdks");
    }

    /**
     * The home of the JDK in a folder, or null. Some hold it one level down, and a macOS build has it in
     * Contents/Home, so a JetBrains Runtime there is jdks/name/jbrsdk-.../Contents/Home.
     */
    static File home(File folder) {
        if (isHome(folder)) return folder;
        File bundled = new File(folder, "Contents/Home");
        if (isHome(bundled)) return bundled;
        File[] inside = folder.listFiles(File::isDirectory);
        if (inside == null) return null;
        for (File child : inside) {
            if (isHome(child)) return child;
            bundled = new File(child, "Contents/Home");
            if (isHome(bundled)) return bundled;
        }
        return null;
    }

    private static boolean isHome(File folder) {
        return new File(folder, "release").isFile();
    }

    /** The home of every JDK under the folder, each with the name of the folder Gradle gave it. */
    public static List<Installed> installed(File folder) {
        List<Installed> out = new ArrayList<>();
        File[] folders = folder.listFiles(File::isDirectory);
        if (folders == null) return out;
        java.util.Arrays.sort(folders);
        for (File each : folders) {
            File home = home(each);
            if (home != null) out.add(new Installed(each.getName(), home));
        }
        return out;
    }

    public static final class Installed {

        final String name;
        public final File home;

        Installed(String name, File home) {
            this.name = name;
            this.home = home;
        }
    }
}
