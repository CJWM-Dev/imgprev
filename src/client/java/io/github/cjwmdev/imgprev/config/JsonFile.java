package io.github.cjwmdev.imgprev.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import io.github.cjwmdev.imgprev.ImgPrevClient;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;

/**
 * How the mod's own JSON files in {@code config/} are read and written. A file that can't be read, or only in part, is copied
 * to {@code <name>.broken} before anything is written over it, so a slip in a hand edit never loses the rest.
 */
public final class JsonFile {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    /** Files to copy aside before the next write, because copying them failed. */
    private static final Set<Path> NOT_COPIED = ConcurrentHashMap.newKeySet();

    private JsonFile() {}

    /** What's in the file, or null if it's missing or empty. Throws if it can't be read, once it's copied aside. */
    public static <T> @Nullable T read(Path p, Class<T> type) throws IOException {
        NOT_COPIED.remove(p);
        try {
            return GSON.fromJson(Files.readString(p), type);
        } catch (NoSuchFileException e) {
            return null;
        } catch (IOException | JsonParseException e) {
            ImgPrevClient.LOG.warn("Couldn't read {}: {}", p, e.toString());
            keepAside(p);
            throw new IOException(e);
        }
    }

    /** Copies the file to {@code .broken}, or {@code .broken2} and so on if that already holds something else. */
    public static boolean keepAside(Path p) {
        String name = p.getFileName() + ".broken";
        try {
            Path to = p.resolveSibling(name);
            for (int n = 2; Files.exists(to); n++) {
                if (Files.mismatch(p, to) < 0) break;
                to = p.resolveSibling(name + n);
            }
            if (!Files.exists(to)) Files.copy(p, to);
            NOT_COPIED.remove(p);
            ImgPrevClient.LOG.warn("Kept a copy of {} as {}", p, to.getFileName());
            return true;
        } catch (IOException e) {
            NOT_COPIED.add(p);
            ImgPrevClient.LOG.warn("Couldn't copy {}: {}", p, e.toString());
            return false;
        }
    }

    /** Written beside the file, then moved over it, so a crash mid-write never leaves half a file. False if it wasn't written. */
    public static boolean write(Path p, Object contents) {
        if (NOT_COPIED.contains(p) && Files.exists(p) && !keepAside(p)) {
            ImgPrevClient.LOG.warn("Not saving {}, to keep what's in it", p);
            return false;
        }
        Path tmp = p.resolveSibling(p.getFileName() + ".tmp");
        try {
            Files.createDirectories(p.getParent());
            Files.writeString(tmp, GSON.toJson(contents));
            try {
                Files.move(tmp, p, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, p, StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (IOException e) {
            ImgPrevClient.LOG.warn("Couldn't save {}: {}", p, e.toString());
            return false;
        }
    }
}
