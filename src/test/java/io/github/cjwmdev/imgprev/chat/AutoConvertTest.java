package io.github.cjwmdev.imgprev.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

class AutoConvertTest {
    static final List<String> COMMANDS = List.of("msg", "pc");

    @Test void onlyListedCommandsAreConverted() {
        assertTrue(AutoConvert.appliesTo("pc look at this", COMMANDS));
        assertTrue(AutoConvert.appliesTo("PC look", COMMANDS), "case doesn't matter");
        assertTrue(AutoConvert.appliesTo("pc", COMMANDS), "even with nothing after it");
        assertFalse(AutoConvert.appliesTo("pcx look", COMMANDS));
        assertFalse(AutoConvert.appliesTo("give @s diamond", COMMANDS));
    }

    @Test void aCommandsSlashCountsTowardsTheLimit() {
        String text = "x".repeat(AutoConvert.MAX_LENGTH);
        assertEquals(AutoConvert.MAX_LENGTH, AutoConvert.sentLength(text, false));
        assertEquals(AutoConvert.MAX_LENGTH + 1, AutoConvert.sentLength(text, true));
    }

    @Test void onlyMessagesTheConversionChangedCanBeTooLong() {
        String limit = "x".repeat(AutoConvert.MAX_LENGTH), over = limit + "x";
        assertTrue(AutoConvert.tooLong(over, ":cat:", false));
        assertTrue(AutoConvert.tooLong(limit, "pc :cat:", true), "the slash takes it over");
        assertFalse(AutoConvert.tooLong(limit, ":cat:", false));
        assertFalse(AutoConvert.tooLong(over, over, false), "nothing was converted");
    }

    @Test void heldMessagesGoOutInTheOrderTheyWereTyped() {
        List<String> sent = new ArrayList<>();
        CompletableFuture<String> first = new CompletableFuture<>(), second = new CompletableFuture<>(), third = new CompletableFuture<>();
        CompletableFuture<Void> held = CompletableFuture.completedFuture(null);
        for (CompletableFuture<String> lookup : List.of(first, second, third)) {
            held = AutoConvert.inOrder(held, lookup, (out, err) -> sent.add(err == null ? out : "failed"));
        }
        second.complete("second");
        assertEquals(List.of(), sent, "waits for the one before it");
        first.completeExceptionally(new IllegalStateException());
        assertEquals(List.of("failed", "second"), sent, "a failed lookup doesn't hold up the rest");
        third.complete("third");
        assertEquals(List.of("failed", "second", "third"), sent);
        assertTrue(held.isDone() && !held.isCompletedExceptionally());
    }
}
