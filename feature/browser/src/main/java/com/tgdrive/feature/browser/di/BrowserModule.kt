package com.tgdrive.feature.browser.di

import com.tgdrive.core.zip.ZipUploader
import com.tgdrive.feature.browser.ZipAllExtractor
import com.tgdrive.feature.browser.ZipExtractor
import com.tgdrive.feature.browser.ZipLister
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton

/**
 * Wires [ZipLister] / [ZipExtractor] / [ZipAllExtractor] to [ZipUploader].
 *
 * Tests substitute these by constructing the ViewModel directly with
 * in-memory fakes (see [com.tgdrive.feature.browser.TestZipUploader]).
 */
@Module
@InstallIn(SingletonComponent::class)
object BrowserModule {
    @Provides
    @Singleton
    fun provideZipLister(): ZipLister =
        ZipLister { zipPath ->
            ZipUploader.listEntriesStrict(zipPath)
        }

    @Provides
    @Singleton
    fun provideZipExtractor(): ZipExtractor =
        ZipExtractor { zipPath, entryName, outputDir, password ->
            extractSingleEntry(zipPath, entryName, outputDir, password)
        }

    @Provides
    @Singleton
    fun provideZipAllExtractor(): ZipAllExtractor =
        ZipAllExtractor { zipPath, outputDir, password ->
            ZipUploader.extractAll(zipPath, outputDir, password)
        }

    /**
     * Extract a single entry from a ZIP archive preserving the entry's internal subpath.
     */
    private fun extractSingleEntry(
        zipPath: String,
        entryName: String,
        outputDir: File,
        password: String?,
    ): String? {
        return try {
            outputDir.mkdirs()
            val outRoot = outputDir.canonicalFile.canonicalPath + File.separator
            val openZip =
                if (!password.isNullOrBlank()) {
                    net.lingala.zip4j.ZipFile(File(zipPath), password.toCharArray())
                } else {
                    net.lingala.zip4j.ZipFile(File(zipPath))
                }
            openZip.use { zip ->
                val header = zip.getFileHeader(entryName) ?: return null
                if (header.isDirectory) return null
                val uncomp = header.uncompressedSize.coerceAtLeast(0L)
                if (uncomp > 2L * 1024 * 1024 * 1024) {
                    com.tgdrive.core.common.Log.w("ZipExtractor: entry '$entryName' exceeds 2 GB limit")
                    return null
                }
                if (uncomp > 10L * 1024 * 1024 && header.compressedSize > 0L && (uncomp / header.compressedSize) > 100L) {
                    com.tgdrive.core.common.Log.w("ZipExtractor: suspicious compression ratio in '$entryName'")
                    return null
                }
                val targetFile = File(outputDir, header.fileName)
                if (!targetFile.canonicalFile.canonicalPath.startsWith(outRoot)) {
                    com.tgdrive.core.common.Log.w("ZipExtractor: Zip-Slip entry rejected: '${header.fileName}'")
                    return null
                }
                targetFile.parentFile?.mkdirs()
                var actualWritten = 0L
                val buf = ByteArray(64 * 1024)
                try {
                    zip.getInputStream(header).use { input ->
                        java.io.FileOutputStream(targetFile).use { output ->
                            while (true) {
                                val read = input.read(buf)
                                if (read <= 0) break
                                actualWritten += read
                                if (actualWritten > 2L * 1024 * 1024 * 1024) {
                                    throw SecurityException("Entry '$entryName' exceeds 2 GB actual size limit")
                                }
                                if (actualWritten > 10L * 1024 * 1024 &&
                                    header.compressedSize > 0L &&
                                    (actualWritten / header.compressedSize) > 100L
                                ) {
                                    throw SecurityException("Suspicious actual compression ratio in '$entryName'")
                                }
                                output.write(buf, 0, read)
                            }
                        }
                    }
                } catch (t: Throwable) {
                    runCatching { targetFile.delete() }
                    throw t
                }
                targetFile.absolutePath
            }
        } catch (t: Throwable) {
            com.tgdrive.core.common.Log
                .w("ZipExtractor: failed to extract '$entryName'", t)
            null
        }
    }
}
