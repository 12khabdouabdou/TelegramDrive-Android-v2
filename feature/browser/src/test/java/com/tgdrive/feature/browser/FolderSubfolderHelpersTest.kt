package com.tgdrive.feature.browser

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class FolderSubfolderHelpersTest {

    @Test
    fun `normalizeVirtualPath trims slashes and normalizes backslashes`() {
        assertThat(FolderSubfolderHelpers.normalizeVirtualPath(" /work\\2026/docs/ "))
            .isEqualTo("work/2026/docs")
        assertThat(FolderSubfolderHelpers.normalizeVirtualPath("///")).isEmpty()
    }

    @Test
    fun `sanitizeSubfolderSegment strips outer whitespace and replaces inner slashes`() {
        assertThat(FolderSubfolderHelpers.sanitizeSubfolderSegment(" /Tax\\2026/ "))
            .isEqualTo("Tax_2026")
    }

    @Test
    fun `matchesSubfolderPrefix checks exact or segment boundary match`() {
        assertThat(FolderSubfolderHelpers.matchesSubfolderPrefix("work/2026", "work")).isTrue()
        assertThat(FolderSubfolderHelpers.matchesSubfolderPrefix("work", "work")).isTrue()
        assertThat(FolderSubfolderHelpers.matchesSubfolderPrefix("work2/2026", "work")).isFalse()
        assertThat(FolderSubfolderHelpers.matchesSubfolderPrefix("", "")).isTrue()
        assertThat(FolderSubfolderHelpers.matchesSubfolderPrefix("work", "")).isFalse()
    }

    @Test
    fun `rewriteSubfolderPrefix rewrites exact match and nested descendants only`() {
        assertThat(FolderSubfolderHelpers.rewriteSubfolderPrefix("work", "work", "archive"))
            .isEqualTo("archive")
        assertThat(FolderSubfolderHelpers.rewriteSubfolderPrefix("work/2026/a", "work", "archive"))
            .isEqualTo("archive/2026/a")
        assertThat(FolderSubfolderHelpers.rewriteSubfolderPrefix("work2/a", "work", "archive"))
            .isEqualTo("work2/a")
    }
}
