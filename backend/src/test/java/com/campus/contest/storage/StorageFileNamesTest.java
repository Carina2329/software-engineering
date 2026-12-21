package com.campus.contest.storage;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StorageFileNamesTest {

    @Test
    void rejectsPathSeparatorsTraversalAndControlCharacters() {
        assertThatThrownBy(() -> StorageFileNames.requireSafeOriginalName("foo.pdf/../../other"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> StorageFileNames.requireSafeOriginalName("..\\evil.pdf"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> StorageFileNames.requireSafeOriginalName("a.\u0000pdf"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> StorageFileNames.requireSafeOriginalName("."))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> StorageFileNames.requireSafeOriginalName(".."))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsBlankAndOverlongNames() {
        assertThatThrownBy(() -> StorageFileNames.requireSafeOriginalName("   "))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> StorageFileNames.requireSafeOriginalName("x".repeat(256)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void onlyReturnsSimpleAlphanumericExtensions() {
        assertThat(StorageFileNames.safeExtension("report.PDF")).isEqualTo(".pdf");
        assertThat(StorageFileNames.safeExtension("archive.tar.gz")).isEqualTo(".gz");
        assertThat(StorageFileNames.safeExtension("foo.pdf/../../evil")).isEmpty();
        assertThat(StorageFileNames.safeExtension("no-extension")).isEmpty();
        assertThat(StorageFileNames.safeExtension("bad." + "x".repeat(11))).isEmpty();
    }

    @Test
    void derivesMimeOnlyForRecognizedSafeNames() {
        assertThat(StorageFileNames.detectMimeType("report.pdf"))
                .isEqualTo("application/pdf");
        assertThat(StorageFileNames.detectMimeType("foo.pdf/../../evil")).isNull();
        assertThat(StorageFileNames.detectMimeType("report.unknown")).isNull();
    }
}
