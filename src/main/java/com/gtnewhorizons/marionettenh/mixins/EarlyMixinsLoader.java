package com.gtnewhorizons.marionettenh.mixins;

import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.gtnewhorizon.gtnhmixins.IEarlyMixinLoader;
import com.gtnewhorizon.gtnhmixins.builders.IMixins;

import cpw.mods.fml.relauncher.IFMLLoadingPlugin;

/**
 * Coremod for the early mixins. It also loads RenderDoc when -Dmarionette.renderdoc is set, because RenderDoc has to be
 * in the process before the game creates its GL context, and coremods run before the window opens.
 */
@IFMLLoadingPlugin.MCVersion("1.7.10")
@IFMLLoadingPlugin.Name("MarionetteNH")
public class EarlyMixinsLoader implements IFMLLoadingPlugin, IEarlyMixinLoader {

    private static final Logger LOG = LogManager.getLogger("marionettenh");
    /** Set to the loaded library's path once it's in, read by capture-frame. */
    public static final String RENDERDOC_LOADED = "marionette.renderdoc.loaded";

    static {
        loadRenderDoc();
        acceptStartupQueries();
    }

    /**
     * Says yes to FML's startup questions, like the missing blocks/items screen on a world made with other mods. The
     * game
     * sits on that screen until someone clicks, which hangs a launch. FML still backs the world up first. Pass
     * -Dfml.queryResult=cancel to answer no instead.
     */
    private static void acceptStartupQueries() {
        if (System.getProperty("fml.queryResult") != null) return;
        System.setProperty("fml.queryResult", "confirm");
        LOG.info("Set fml.queryResult=confirm, FML startup questions get answered yes");
    }

    private static void loadRenderDoc() {
        String wanted = System.getProperty("marionette.renderdoc");
        // launch --renderdoc passes it this way, a path with spaces can't go through JAVA_TOOL_OPTIONS on Java 8.
        if (wanted == null || wanted.isEmpty()) wanted = System.getenv("MARIONETTE_RENDERDOC");
        if (wanted == null || wanted.isEmpty() || "false".equalsIgnoreCase(wanted)) return;
        File library = "true".equalsIgnoreCase(wanted) ? defaultRenderDoc() : new File(wanted);
        if (library == null || !library.isFile()) {
            LOG.error("RenderDoc not found at {}, set -Dmarionette.renderdoc=<path to the library>", library);
            return;
        }
        try {
            System.load(library.getAbsolutePath());
            System.setProperty(RENDERDOC_LOADED, library.getAbsolutePath());
            LOG.info("Loaded RenderDoc from {}, capture-frame or F12 will capture", library);
        } catch (Throwable t) {
            LOG.error("Could not load RenderDoc from {}", library, t);
        }
    }

    private static File defaultRenderDoc() {
        String os = System.getProperty("os.name", "")
            .toLowerCase();
        if (os.contains("win")) {
            String programFiles = System.getenv("ProgramFiles");
            return new File(programFiles == null ? "C:\\Program Files" : programFiles, "RenderDoc\\renderdoc.dll");
        }
        for (String path : new String[] { "/usr/lib/librenderdoc.so", "/usr/lib64/librenderdoc.so",
            "/usr/local/lib/librenderdoc.so", "/usr/lib/x86_64-linux-gnu/librenderdoc.so" }) {
            if (new File(path).isFile()) return new File(path);
        }
        return null;
    }

    @Override
    public String[] getASMTransformerClass() {
        return null;
    }

    @Override
    public String getModContainerClass() {
        return null;
    }

    @Override
    public String getSetupClass() {
        return null;
    }

    @Override
    public void injectData(Map<String, Object> data) {}

    @Override
    public String getAccessTransformerClass() {
        return null;
    }

    @Override
    public String getMixinConfig() {
        return "mixins.marionettenh.early.json";
    }

    @Override
    public List<String> getMixins(Set<String> loadedCoreMods) {
        return IMixins.getEarlyMixins(Mixins.class, loadedCoreMods);
    }
}
