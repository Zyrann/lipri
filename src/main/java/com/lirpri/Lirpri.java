package com.lirpri;

import com.lirpri.log.BuildLog;
import com.lirpri.log.LirpriFiles;
import com.lirpri.data.StorageFormat;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/** Shared constants and the two process-wide helpers (file locations, build log). */
public final class Lirpri {
    private Lirpri() {
    }

    public static final String MOD_ID = StorageFormat.ID;
    public static final Logger LOG = LoggerFactory.getLogger("Lirpri");

    private static LirpriFiles files;
    private static BuildLog buildLog;

    /** {@code <game dir>/Lirpri/...} */
    public static synchronized LirpriFiles files() {
        if (files == null) {
            files = LirpriFiles.forGameDirectory(FabricLoader.getInstance().getGameDir(), StorageFormat.previousId(), LOG::warn);
        }
        return files;
    }

    /** The one build log. Also mirrors INFO/WARN/ERROR lines into the normal game log (logs/latest.log). */
    public static synchronized BuildLog buildLog() {
        if (buildLog == null) {
            buildLog = new BuildLog(files(), LOG::info);
        }
        return buildLog;
    }

    /** Version of an installed mod, or null if it is not installed. */
    public static String modVersion(String modId) {
        return FabricLoader.getInstance().getModContainer(modId)
            .map(ModContainer::getMetadata)
            .map(meta -> meta.getVersion().getFriendlyString())
            .orElse(null);
    }

    /** Lines describing the environment; written at the top of every build log so a pasted log is self-explanatory. */
    public static List<String> environmentLines() {
        List<String> lines = new ArrayList<>();
        lines.add("Lirpri " + modVersion(MOD_ID));
        lines.add("Minecraft " + modVersion("minecraft") + ", Fabric Loader " + modVersion("fabricloader")
            + ", Fabric API " + modVersion("fabric-api"));
        lines.add("Litematica " + modVersion("litematica") + ", MaLiLib " + modVersion("malilib"));
        return lines;
    }
}
