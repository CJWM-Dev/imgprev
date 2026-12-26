package io.github.cjwmdev.imgprev.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import io.github.cjwmdev.imgprev.ImgPrevClient;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** How the mod's own JSON files in {@code config/} are read and written. */
public final class JsonFile {
    public static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private JsonFile() {}

    /** Written beside the file, then moved over it, so a crash mid-write never leaves half a file. */
    public static void write(Path p, Object contents) {
        Path tmp = p.resolveSibling(p.getFileName() + ".tmp");
        try {
            Files.createDirectories(p.getParent());
            Files.writeString(tmp, GSON.toJson(contents));
            try {
                Files.move(tmp, p, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, p, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            ImgPrevClient.LOG.warn("Couldn't save {}: {}", p, e.toString());
        }
    }
}
