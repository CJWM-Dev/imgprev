package io.github.cjwmdev.imgprev.upload;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import io.github.cjwmdev.imgprev.config.ImgPrevConfig;
import io.github.cjwmdev.imgprev.image.MediaException;
import io.github.cjwmdev.imgprev.token.TokenCodec;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.imageio.ImageIO;
import net.minecraft.SharedConstants;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Uploads go to a local server here; nothing is sent anywhere else. */
class UploaderTest {
    @TempDir Path dir;
    HttpServer server;
    final AtomicInteger length = new AtomicInteger(-1);

    @AfterEach void stop() { if (server != null) server.stop(0); }

    static byte[] png(int w, int h, boolean noise) throws IOException {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Random r = new Random(1);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) img.setRGB(x, y, noise ? r.nextInt() | 0xFF000000 : 0xFF336699);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    /** Answers every upload with {@code status} and {@code reply}, remembering the last request's body and content type. */
    URI serve(int status, String reply, AtomicReference<byte[]> body, AtomicReference<String> type) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api.php", ex -> {
            body.set(ex.getRequestBody().readAllBytes());
            type.set(ex.getRequestHeaders().getFirst("Content-Type"));
            String declared = ex.getRequestHeaders().getFirst("Content-Length");
            length.set(declared == null ? -1 : Integer.parseInt(declared));
            byte[] out = reply.getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(status, out.length);
            ex.getResponseBody().write(out);
            ex.close();
        });
        server.start();
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/api.php");
    }

    @Test void temporaryUploadsSendTheLifetimeAndBecomeLitterboxTokens() throws Exception {
        AtomicReference<byte[]> body = new AtomicReference<>();
        AtomicReference<String> type = new AtomicReference<>();
        URI endpoint = serve(200, "https://litter.catbox.moe/toh6ua.png\n", body, type);
        byte[] png = png(8, 8, false);
        String reply = Uploader.post(endpoint, UploadMode.TEMPORARY, "24h", Uploader.prepare(png, 1 << 20, 64));
        String token = Uploader.token(UploadMode.TEMPORARY, reply);
        assertEquals(TokenCodec.encode("https://litter.catbox.moe/toh6ua.png").orElseThrow(), token);
        assertEquals("litterbox", TokenCodec.decode(token).orElseThrow().codec().name());

        String sent = new String(body.get(), StandardCharsets.ISO_8859_1);
        String boundary = type.get().substring(type.get().indexOf("boundary=") + 9);
        assertTrue(type.get().startsWith("multipart/form-data"), type.get());
        assertTrue(sent.contains("name=\"reqtype\"\r\n\r\nfileupload\r\n"), sent);
        assertTrue(sent.contains("name=\"time\"\r\n\r\n24h\r\n"), sent);
        assertTrue(sent.contains("name=\"fileToUpload\"; filename=\"image.png\""), "neutral file name");
        assertEquals(body.get().length, length.get(), "the length is declared up front, not sent in chunks");
        assertTrue(sent.endsWith("\r\n--" + boundary + "--\r\n"));
        int start = sent.indexOf("\r\n\r\n", sent.indexOf("fileToUpload")) + 4;
        byte[] file = Arrays.copyOfRange(body.get(), start, start + png.length);
        assertArrayEquals(png, file, "the file's bytes, unchanged");
    }

    @Test void permanentUploadsSendNoLifetime() throws Exception {
        AtomicReference<byte[]> body = new AtomicReference<>();
        URI endpoint = serve(200, "https://files.catbox.moe/abc123.png", body, new AtomicReference<>());
        String reply = Uploader.post(endpoint, UploadMode.PERMANENT, "24h", Uploader.prepare(png(4, 4, false), 1 << 20, 64));
        assertEquals("catbox", TokenCodec.decode(Uploader.token(UploadMode.PERMANENT, reply)).orElseThrow().codec().name());
        assertFalse(new String(body.get(), StandardCharsets.ISO_8859_1).contains("name=\"time\""));
    }

    @Test void refusalsAndOddAnswersBecomeMessages() throws Exception {
        URI endpoint = serve(412, "<b>File too large</b>", new AtomicReference<>(), new AtomicReference<>());
        Uploader.Prepared p = Uploader.prepare(png(4, 4, false), 1 << 20, 64);
        MediaException refused = assertThrows(MediaException.class, () -> Uploader.post(endpoint, UploadMode.TEMPORARY, "1h", p));
        assertEquals("Litterbox refused the upload (HTTP 412): File too large", refused.getMessage());

        assertEquals("Catbox didn't send back a link: Something went wrong",
            assertThrows(MediaException.class, () -> Uploader.token(UploadMode.PERMANENT, "Something went wrong")).getMessage());
        assertThrows(MediaException.class, () -> Uploader.token(UploadMode.TEMPORARY, "https://files.catbox.moe/abc123.png"), "wrong host for the mode");
        assertThrows(MediaException.class, () -> Uploader.token(UploadMode.PERMANENT, "https://files.catbox.moe/abc123.exe"), "not an image link");
        assertThrows(MediaException.class, () -> Uploader.token(UploadMode.PERMANENT, ""));
    }

    /** A site that accepts the upload, answers with {@code start} and then goes quiet until the client hangs up. */
    void assertGivesUp(String start) throws Exception {
        try (ServerSocket site = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            CompletableFuture<Boolean> hungUp = new CompletableFuture<>();
            Thread.ofVirtual().start(() -> {
                try (Socket s = site.accept()) {
                    s.getOutputStream().write(start.getBytes(StandardCharsets.US_ASCII));
                    s.getInputStream().transferTo(OutputStream.nullOutputStream());   // returns once the client closes
                    hungUp.complete(true);
                } catch (IOException e) {
                    hungUp.complete(true);
                }
            });
            URI endpoint = URI.create("http://127.0.0.1:" + site.getLocalPort() + "/api.php");
            Uploader.Prepared p = Uploader.prepare(png(4, 4, false), 1 << 20, 64);
            HttpTimeoutException e = assertTimeoutPreemptively(Duration.ofSeconds(20), () -> assertThrows(HttpTimeoutException.class,
                () -> Uploader.post(endpoint, UploadMode.TEMPORARY, "1h", p, Duration.ofMillis(500))));
            assertEquals("Litterbox took too long to answer", Uploader.describe(e, UploadMode.TEMPORARY));
            assertTrue(hungUp.get(10, TimeUnit.SECONDS), "the connection is closed too");
        }
    }

    @Test void sitesThatNeverFinishAnsweringAreGivenUpOn() throws Exception {
        assertGivesUp("");
        assertGivesUp("HTTP/1.1 200 OK\r\nContent-Length: 40\r\n\r\nhttps://litter");   // headers in time, the rest never
    }

    @Test void endlessAnswersAreCutOff() throws Exception {
        URI endpoint = serve(200, "x".repeat(Uploader.MAX_REPLY + 1), new AtomicReference<>(), new AtomicReference<>());
        Uploader.Prepared p = Uploader.prepare(png(4, 4, false), 1 << 20, 64);
        assertThrows(IOException.class, () -> Uploader.post(endpoint, UploadMode.TEMPORARY, "1h", p));
    }

    @Test void onlyImagesAreSentAndBigStillsAreShrunk() throws Exception {
        assertThrows(MediaException.class, () -> Uploader.prepare("not an image".getBytes(StandardCharsets.UTF_8), 1 << 20, 64));
        byte[] small = png(8, 8, false);
        assertEquals("png", Uploader.prepare(small, 1 << 20, 64).ext());
        assertArrayEquals(small, Uploader.prepare(small, 1 << 20, 64).bytes(), "small files are sent as they are");

        byte[] big = png(300, 200, true);   // noise doesn't compress
        Uploader.Prepared shrunk = Uploader.prepare(big, big.length - 1, 64);
        assertEquals("jpg", shrunk.ext());
        BufferedImage out = ImageIO.read(new ByteArrayInputStream(shrunk.bytes()));
        assertEquals(64, out.getWidth());
        assertEquals(43, out.getHeight());

        byte[] cutShort = Arrays.copyOf(big, big.length / 2);
        assertEquals("Couldn't read the image", assertThrows(MediaException.class, () -> Uploader.prepare(cutShort, 1000, 64)).getMessage());

        byte[] gif = "GIF89a....".getBytes(StandardCharsets.ISO_8859_1);
        assertEquals("gif", Uploader.prepare(gif, 1 << 20, 64).ext());
        assertThrows(MediaException.class, () -> Uploader.prepare(gif, 4, 64), "animations aren't shrunk");
        byte[] webp = "RIFF\0\0\0\0WEBPVP8 ".getBytes(StandardCharsets.ISO_8859_1);
        assertEquals("webp", Uploader.prepare(webp, 1 << 20, 64).ext());
    }

    @Test void shrinkingAveragesPixelsInsteadOfSkippingThem() {
        BufferedImage stripes = new BufferedImage(192, 96, BufferedImage.TYPE_INT_RGB);   // 3 to 1, and every third column black
        for (int y = 0; y < 96; y++) for (int x = 0; x < 192; x++) stripes.setRGB(x, y, x % 3 == 1 ? 0 : 0xFFFFFF);
        BufferedImage out = Uploader.scaled(stripes, 64);
        assertEquals(64, out.getWidth());
        assertEquals(32, out.getHeight());
        for (int x = 1; x < 63; x++) {
            int grey = out.getRGB(x, 16) & 0xFF;
            assertTrue(grey > 130 && grey < 210, "two thirds white, not only the black or white columns: " + grey);
        }
    }

    @Test void onlyImageFilesDirectlyInTheFolderCanBeFound() throws IOException {
        Path shots = Files.createDirectories(dir.resolve("screenshots"));
        Files.write(shots.resolve("old.png"), png(2, 2, false));
        Files.write(shots.resolve("new.jpg"), png(2, 2, false));
        Files.writeString(shots.resolve("notes.txt"), "x");
        Files.createDirectories(shots.resolve("sub"));
        Files.write(shots.resolve("sub/inner.png"), png(2, 2, false));
        Files.write(dir.resolve("outside.png"), png(2, 2, false));
        Files.setLastModifiedTime(shots.resolve("old.png"), FileTime.fromMillis(1_000_000));
        Files.setLastModifiedTime(shots.resolve("new.jpg"), FileTime.fromMillis(2_000_000));

        assertEquals(List.of("new.jpg", "old.png"), Uploader.images(shots), "newest first, images only");
        assertTrue(Uploader.find(shots, "old.png").isPresent());
        for (String bad : new String[] {"notes.txt", "sub/inner.png", "sub\\inner.png", "../outside.png", "..", "missing.png", "", "a\0.png",
                dir.resolve("outside.png").toString(), "C:outside.png"}) {
            assertTrue(Uploader.find(shots, bad).isEmpty(), bad);
        }
        assertEquals(List.of(), Uploader.images(dir.resolve("none")), "no folder yet");
    }

    @Test void linksToFilesElsewhereAreNotSent() throws IOException {
        Path secret = Files.write(dir.resolve("secret.png"), png(2, 2, false));
        Path shots = Files.createDirectories(dir.resolve("screenshots"));
        Path linkedFolder = dir.resolve("linked");
        try {
            Files.createSymbolicLink(shots.resolve("link.png"), secret);
            Files.createSymbolicLink(linkedFolder, shots);
        } catch (IOException | UnsupportedOperationException e) {
            Assumptions.abort("no symbolic links here (Windows needs a permission for them)");
        }
        assertTrue(Uploader.find(shots, "link.png").isEmpty());
        assertEquals(List.of(), Uploader.images(shots), "nor is it the newest screenshot");

        Files.write(shots.resolve("real.png"), png(2, 2, false));
        assertTrue(Uploader.find(linkedFolder, "real.png").isPresent(), "a screenshots folder shared between installs still works");
    }

    @Test void refusalsExplainServerTroubleWithoutQuotingErrorPages() {
        // Litterbox's firewall answers with a styled HTML page; its text used to be pasted into chat.
        String page = "<!DOCTYPE html><html><head><title>500 | Internal Server Error</title><style>:root{--color-bg-primary:#07354a}</style>";
        assertEquals("Litterbox is having problems (HTTP 500). Try again in a few minutes, or upload to Catbox instead, "
            + "which keeps it for good (/imgprev uploads permanent)", Uploader.refusal(UploadMode.TEMPORARY, 500, page));
        assertEquals("Catbox is having problems (HTTP 502). Try again in a few minutes", Uploader.refusal(UploadMode.PERMANENT, 502, ""));
        assertEquals("Litterbox is turning uploads away for now (HTTP 403). Wait a few minutes and try again",
            Uploader.refusal(UploadMode.TEMPORARY, 403, page));
        assertEquals("Litterbox refused the upload (HTTP 412): No file!", Uploader.refusal(UploadMode.TEMPORARY, 412, "No file!"));
        assertEquals("Litterbox refused the upload (HTTP 400)", Uploader.refusal(UploadMode.TEMPORARY, 400, "<html><body>Bad</body></html>"));
    }

    @Test void aFileThatCantBeReadIsntBlamedOnTheConnection() {
        CompletionException gone = assertThrows(CompletionException.class,
            () -> Uploader.upload(dir.resolve("gone.png"), UploadMode.TEMPORARY, "1h").join());   // fails before anything is sent
        assertEquals("Couldn't read the file", Uploader.describe(gone, UploadMode.TEMPORARY));
    }

    @Test void errorAnswersAreShortenedToOneLine() {
        assertEquals("a b", Uploader.shorten("  a\n\n<br>b "));
        assertEquals(80, Uploader.shorten("x".repeat(500)).length());
    }

    /** The game's own message: the file's name, which opens the file when clicked. */
    static Component saved(String name) {
        return Component.translatable("screenshot.success", Component.literal(name)
            .withStyle(s -> s.withClickEvent(new ClickEvent.OpenFile(Path.of("screenshots", name).toAbsolutePath()))));
    }

    @Test void screenshotMessagesGetAShareButton() {
        ImgPrevConfig cfg = new ImgPrevConfig();
        Component msg = saved("2026-11-01_12.00.00.png");
        Component shared = ScreenshotShare.apply(msg, cfg);
        String command = shared.visit((style, text) -> style.getClickEvent() instanceof ClickEvent.SuggestCommand s
            ? java.util.Optional.of(s.command()) : java.util.Optional.<String>empty(), Style.EMPTY).orElseThrow();
        assertEquals("/img upload 2026-11-01_12.00.00.png", command);

        Component other = Component.literal("Saved screenshot as x.png");
        assertTrue(ScreenshotShare.apply(other, cfg) == other, "only the real screenshot message");
        Component odd = saved("x.txt");
        assertTrue(ScreenshotShare.apply(odd, cfg) == odd, "only images");
    }

    @Test void autoUploadReplacesTheShareButton() {
        ImgPrevConfig cfg = new ImgPrevConfig();
        assertFalse(cfg.autoUploadScreenshots, "off by default");
        cfg.autoUploadScreenshots = true;
        Component msg = saved("2026-11-01_12.00.00.png");
        assertTrue(ScreenshotShare.apply(msg, cfg) == msg, "no [Share]: it's uploading already");
        assertEquals(java.util.Optional.of("2026-11-01_12.00.00.png"), ScreenshotShare.fileName(msg));
        assertTrue(ScreenshotShare.fileName(Component.literal("2026-11-01_12.00.00.png")).isEmpty());
    }

    @Test void aServersCopyOfTheScreenshotMessageIsIgnored() {
        Component forged = Component.translatable("screenshot.success", Component.literal("old.png")
            .withStyle(s -> s.withClickEvent(new ClickEvent.SuggestCommand("/img upload old.png"))));
        assertTrue(ScreenshotShare.fileName(forged).isEmpty(), "nothing to auto-upload");
        assertTrue(ScreenshotShare.apply(forged, new ImgPrevConfig()) == forged, "no [Share]");
        assertTrue(ScreenshotShare.fileName(Component.translatable("screenshot.success", "old.png")).isEmpty());
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();   // the click actions' codecs need the registries
        assertFalse(ClickEvent.Action.OPEN_FILE.isAllowedFromServer(), "what makes the real one real: this can't come from the network");
    }

    @Test void onlyJustTakenScreenshotsAreAutoUploaded() throws IOException {
        Path shot = Files.writeString(dir.resolve("a.png"), "x");
        long now = Files.getLastModifiedTime(shot).toMillis();
        assertTrue(ScreenshotShare.fresh(shot, now + 5_000));
        assertFalse(ScreenshotShare.fresh(shot, now + ScreenshotShare.FRESH_MS + 1), "an old screenshot named in a message");
        assertFalse(ScreenshotShare.fresh(dir.resolve("missing.png"), now));
    }
}
