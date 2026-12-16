package com.tgdrive.app.nav

import com.google.common.truth.Truth.assertThat
import com.tgdrive.core.datastore.FileFilter
import org.junit.jupiter.api.Test

class AppRoutesTest {

    @Test
    fun `route builders encode special characters safely`() {
        assertThat(AppRoutes.localPdf("/tmp/a b#1?.pdf", "My & Doc"))
            .isEqualTo("local_pdf?path=%2Ftmp%2Fa%20b%231%3F.pdf&title=My%20%26%20Doc")
        assertThat(AppRoutes.zipHtml(10L, 20L, "sub/index 1.html", "/cache/a b.zip"))
            .isEqualTo("zip_html/20?chatId=10&entry=sub%2Findex%201.html&localZip=%2Fcache%2Fa%20b.zip")
        assertThat(AppRoutes.zipHtml(10L, 20L, "index.html", null))
            .isEqualTo("zip_html/20?chatId=10&entry=index.html&localZip=")
        assertThat(AppRoutes.folder(55L, "Docs / Work", filter = FileFilter.DOCUMENTS, virtualPath = "a/b c"))
            .isEqualTo("folder/55/Docs%20%2F%20Work?filter=DOCUMENTS&virtualPath=a%2Fb%20c")
        assertThat(AppRoutes.folder(55L, "Main"))
            .isEqualTo("folder/55/Main")
        assertThat(AppRoutes.search()).isEqualTo("search")
        assertThat(AppRoutes.search("invoice 2026")).isEqualTo("search?q=invoice%202026")
    }

    @Test
    fun `isFullscreenMediaRoute identifies all fullscreen viewers accurately`() {
        assertThat(AppRoutes.isFullscreenMediaRoute(null)).isFalse()
        assertThat(AppRoutes.isFullscreenMediaRoute("main")).isFalse()
        assertThat(AppRoutes.isFullscreenMediaRoute("vault")).isFalse()
        assertThat(AppRoutes.isFullscreenMediaRoute("zip/10?chatId=1")).isFalse()

        assertThat(AppRoutes.isFullscreenMediaRoute("video/10?chatId=1")).isTrue()
        assertThat(AppRoutes.isFullscreenMediaRoute("local_video?path=a")).isTrue()
        assertThat(AppRoutes.isFullscreenMediaRoute("image/10?chatId=1")).isTrue()
        assertThat(AppRoutes.isFullscreenMediaRoute("pdf/10?chatId=1")).isTrue()
        assertThat(AppRoutes.isFullscreenMediaRoute("local_pdf?path=a")).isTrue()
        assertThat(AppRoutes.isFullscreenMediaRoute("text/10?chatId=1")).isTrue()
        assertThat(AppRoutes.isFullscreenMediaRoute("local_text?path=a")).isTrue()
        assertThat(AppRoutes.isFullscreenMediaRoute("html/10?chatId=1")).isTrue()
        assertThat(AppRoutes.isFullscreenMediaRoute("zip_html/10?chatId=1")).isTrue()
        assertThat(AppRoutes.isFullscreenMediaRoute("local_html?path=a")).isTrue()
    }
}
