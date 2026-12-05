package com.mos.security;

import com.mos.testsupport.UnitTest;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@UnitTest
class PasswordHasherTest {

    private final PasswordHasher passwordHasher = new PasswordHasher();

    @Test
    void shouldProduceDifferentSaltedHashesThatBothMatch() {
        String raw = "MosSecret@2026";
        String firstHash = passwordHasher.hash(raw);
        String secondHash = passwordHasher.hash(raw);

        assertNotEquals(firstHash, secondHash);
        assertTrue(firstHash.startsWith("pbkdf2-sha256$310000$"));
        assertTrue(secondHash.startsWith("pbkdf2-sha256$310000$"));
        assertTrue(passwordHasher.matches(raw, firstHash));
        assertTrue(passwordHasher.matches(raw, secondHash));
        assertFalse(passwordHasher.matches("WrongPassword", firstHash));
    }

    @Test
    void shouldRejectTamperedOrMalformedEncodedHashes() {
        String encoded = passwordHasher.hash("MosSecret@2026");
        char lastChar = encoded.charAt(encoded.length() - 1);
        char flipped = lastChar == 'A' ? 'B' : 'A';
        String tampered = encoded.substring(0, encoded.length() - 1) + flipped;

        assertFalse(passwordHasher.matches("MosSecret@2026", tampered));
        assertFalse(passwordHasher.matches("MosSecret@2026", null));
        assertFalse(passwordHasher.matches("MosSecret@2026", ""));
        assertFalse(passwordHasher.matches("MosSecret@2026", "md5$1234"));
        assertFalse(passwordHasher.matches("MosSecret@2026", "pbkdf2-sha256$10$abc$def"));
        assertFalse(passwordHasher.matches("MosSecret@2026", "pbkdf2-sha256$310000$***$***"));
        assertFalse(passwordHasher.matches(null, encoded));
        assertFalse(passwordHasher.matches("", encoded));
    }

    @Test
    void shouldRejectEmptyPasswordOnHash() {
        assertThrows(IllegalArgumentException.class, () -> passwordHasher.hash(null));
        assertThrows(IllegalArgumentException.class, () -> passwordHasher.hash(""));
    }

    @Test
    void shouldRejectOutOfRangeIterations() {
        assertThrows(IllegalArgumentException.class, () -> new PasswordHasher(999));
        assertThrows(IllegalArgumentException.class, () -> new PasswordHasher(10_000_000));
    }
}
