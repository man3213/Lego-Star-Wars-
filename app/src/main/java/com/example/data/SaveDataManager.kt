package com.example.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

data class SavedataEntry(
    val folderName: String,
    val regionLabel: String,
    val path: String,
    val fileCount: Int,
    val sizeBytes: Long,
    val lastModifiedMs: Long
) {
    val sizeKb: Long get() = (sizeBytes / 1024L).coerceAtLeast(1L)
}

object SaveDataManager {

    private val ALLOWED_ID_PREFIXES = listOf("ULUS10531", "ULES01446")
    private val PSP_ID_REGEX = Regex("^[A-Z]{4}[0-9]{5}")
    private const val MAX_FILES = 200
    private const val MAX_TOTAL_BYTES = 64L * 1024L * 1024L
    private const val MAX_STATE_BYTES = 128L * 1024L * 1024L

    fun getPspSavedataDir(savesDir: File): File {
        return File(savesDir, "PSP/SAVEDATA").apply { mkdirs() }
    }

    fun listSavedata(savesDir: File): List<SavedataEntry> {
        val root = getPspSavedataDir(savesDir)
        val dirs = root.listFiles()?.filter { it.isDirectory } ?: return emptyList()
        return dirs.mapNotNull { dir ->
            val files = dir.walkTopDown().filter { it.isFile }.toList()
            if (files.isEmpty()) return@mapNotNull null
            val totalSize = files.sumOf { it.length() }
            val newest = files.maxOfOrNull { it.lastModified() } ?: dir.lastModified()
            SavedataEntry(
                folderName = dir.name,
                regionLabel = regionLabelFor(dir.name),
                path = dir.absolutePath,
                fileCount = files.size,
                sizeBytes = totalSize,
                lastModifiedMs = newest
            )
        }.sortedByDescending { it.lastModifiedMs }
    }

    fun deleteSavedata(savesDir: File, entry: SavedataEntry): Boolean {
        return try {
            val rootCanon = getPspSavedataDir(savesDir).canonicalPath + File.separator
            val target = File(entry.path)
            if (!target.canonicalPath.startsWith(rootCanon)) return false
            target.deleteRecursively()
        } catch (_: Exception) {
            false
        }
    }

    fun detectPreferredRegionId(games: List<ImportedGame>): String {
        for (game in games) {
            val file = File(game.path)
            if (!file.exists()) continue
            val check = LegoStarWars3Validator.validateFile(file, game.name)
            if (check is LegoStarWars3Check.Valid) {
                val clean = check.discId.uppercase().replace(Regex("[^A-Z0-9]"), "")
                if (clean.startsWith("ULES01446")) return "ULES01446"
                if (clean.startsWith("ULUS10531")) return "ULUS10531"
            }
        }
        return "ULUS10531"
    }

    fun importSaveFile(
        context: Context,
        repo: LauncherRepository,
        uri: Uri,
        preferredRegionId: String,
        activeGameName: String?
    ): ImportResult {
        val rawName = sanitizeSegment(repo.getFileName(uri))
        val ext = rawName.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "zip" -> importSaveZip(context, repo, uri, rawName, preferredRegionId)
            "state", "ppst" -> importSaveState(context, repo, uri, rawName, activeGameName)
            else -> ImportResult.Error(
                "Format .$ext tidak didukung. Pilih file save data .zip, folder save (ULUS10531 / ULES01446), atau .state/.ppst."
            )
        }
    }

    private fun importSaveState(
        context: Context,
        repo: LauncherRepository,
        uri: Uri,
        rawName: String,
        activeGameName: String?
    ): ImportResult {
        val targetGameName = activeGameName?.takeIf { it.isNotBlank() } ?: rawName
        val destFile = repo.getSaveStateFile(targetGameName)
        destFile.parentFile?.mkdirs()
        val tempFile = File(destFile.parentFile, "${destFile.name}.part")
        return try {
            val input = context.contentResolver.openInputStream(uri)
                ?: return ImportResult.Error("Tidak dapat membuka file save state.")
            var copied = 0L
            input.use { ins ->
                BufferedOutputStream(FileOutputStream(tempFile), 64 * 1024).use { outs ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = ins.read(buf)
                        if (n <= 0) break
                        copied += n
                        if (copied > MAX_STATE_BYTES) {
                            throw IllegalStateException("Ukuran file save state melebihi batas 128 MB.")
                        }
                        outs.write(buf, 0, n)
                    }
                    outs.flush()
                }
            }
            if (copied < 64L) {
                tempFile.delete()
                return ImportResult.Error("File save state kosong atau rusak.")
            }
            if (!tempFile.renameTo(destFile)) {
                tempFile.copyTo(destFile, overwrite = true)
                tempFile.delete()
            }
            ImportResult.Success(destFile.name, destFile.length())
        } catch (e: Exception) {
            tempFile.delete()
            ImportResult.Error("Gagal mengimpor save state: ${e.localizedMessage ?: "error"}")
        }
    }

    private fun importSaveZip(
        context: Context,
        repo: LauncherRepository,
        uri: Uri,
        zipName: String,
        preferredRegionId: String
    ): ImportResult {
        val savesDir = repo.getSavesDir()
        val tempRoot = File(context.cacheDir, "savedata_import_${System.currentTimeMillis()}").apply { mkdirs() }
        return try {
            val input = context.contentResolver.openInputStream(uri)
                ?: return ImportResult.Error("Tidak dapat membuka file zip save data.")
            val tempCanon = tempRoot.canonicalPath + File.separator
            var fileCount = 0
            var totalBytes = 0L

            ZipInputStream(input).use { zis ->
                val buf = ByteArray(32 * 1024)
                while (true) {
                    val entry = zis.nextEntry ?: break
                    try {
                        if (entry.isDirectory) continue
                        val safeRel = sanitizeZipEntryPath(entry.name) ?: continue
                        fileCount++
                        if (fileCount > MAX_FILES) {
                            return ImportResult.Error("Zip berisi terlalu banyak file (maks $MAX_FILES).")
                        }
                        val outFile = File(tempRoot, safeRel)
                        if (!outFile.canonicalPath.startsWith(tempCanon)) {
                            return ImportResult.Error("Zip diblokir karena path tidak aman.")
                        }
                        outFile.parentFile?.mkdirs()
                        BufferedOutputStream(FileOutputStream(outFile), 32 * 1024).use { outs ->
                            while (true) {
                                val n = zis.read(buf)
                                if (n <= 0) break
                                totalBytes += n
                                if (totalBytes > MAX_TOTAL_BYTES) {
                                    return ImportResult.Error("Ukuran ekstrak save data melebihi batas 64 MB.")
                                }
                                outs.write(buf, 0, n)
                            }
                            outs.flush()
                        }
                    } finally {
                        zis.closeEntry()
                    }
                }
            }

            if (fileCount == 0) {
                return ImportResult.Error("File zip kosong atau tidak berisi save data PSP.")
            }

            commitStagedSaveFolders(tempRoot, savesDir, zipName, preferredRegionId)
        } catch (e: Exception) {
            ImportResult.Error("Gagal membaca file zip: ${e.localizedMessage ?: "error"}")
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    fun importSaveFolder(
        context: Context,
        repo: LauncherRepository,
        treeUri: Uri,
        preferredRegionId: String
    ): ImportResult {
        val savesDir = repo.getSavesDir()
        val tempRoot = File(context.cacheDir, "savedata_tree_${System.currentTimeMillis()}").apply { mkdirs() }
        return try {
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val rootName = sanitizeSegment(rootDocId.substringAfterLast('/').substringAfterLast(':'))
                .ifBlank { "SAVEDATA" }
            val stageDir = File(tempRoot, rootName).apply { mkdirs() }
            val counter = CopyCounter()

            copyDocumentTree(
                context = context,
                treeUri = treeUri,
                parentDocId = rootDocId,
                destDir = stageDir,
                depth = 0,
                counter = counter
            )

            if (counter.files == 0) {
                return ImportResult.Error("Folder yang dipilih tidak berisi file save data PSP.")
            }

            commitStagedSaveFolders(tempRoot, savesDir, rootName, preferredRegionId)
        } catch (e: Exception) {
            ImportResult.Error("Gagal mengimpor folder save: ${e.localizedMessage ?: "error"}")
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    private class CopyCounter(var files: Int = 0, var bytes: Long = 0L)

    private fun copyDocumentTree(
        context: Context,
        treeUri: Uri,
        parentDocId: String,
        destDir: File,
        depth: Int,
        counter: CopyCounter
    ) {
        if (depth > 4) return
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            while (cursor.moveToNext()) {
                val docId = if (idIdx >= 0) cursor.getString(idIdx) else continue
                val rawName = if (nameIdx >= 0) cursor.getString(nameIdx) else continue
                val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx) else ""
                val safeName = sanitizeSegment(rawName)
                if (safeName.isBlank()) continue

                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    val subDir = File(destDir, safeName).apply { mkdirs() }
                    copyDocumentTree(context, treeUri, docId, subDir, depth + 1, counter)
                } else {
                    counter.files++
                    if (counter.files > MAX_FILES) {
                        throw IllegalStateException("Folder berisi terlalu banyak file (maks $MAX_FILES).")
                    }
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                    val outFile = File(destDir, safeName)
                    val ins = context.contentResolver.openInputStream(docUri) ?: continue
                    ins.use { input ->
                        BufferedOutputStream(FileOutputStream(outFile), 32 * 1024).use { outs ->
                            val buf = ByteArray(32 * 1024)
                            while (true) {
                                val n = input.read(buf)
                                if (n <= 0) break
                                counter.bytes += n
                                if (counter.bytes > MAX_TOTAL_BYTES) {
                                    throw IllegalStateException("Ukuran folder save melebihi batas 64 MB.")
                                }
                                outs.write(buf, 0, n)
                            }
                            outs.flush()
                        }
                    }
                }
            }
        }
    }

    private fun commitStagedSaveFolders(
        tempRoot: File,
        savesDir: File,
        sourceLabel: String,
        preferredRegionId: String
    ): ImportResult {
        val markerParents = tempRoot.walkTopDown()
            .filter {
                it.isFile && (
                    it.name.equals("DATA.BIN", ignoreCase = true) ||
                        it.name.equals("PARAM.SFO", ignoreCase = true)
                    )
            }
            .mapNotNull { it.parentFile }
            .distinctBy { it.canonicalPath }
            .toList()

        if (markerParents.isEmpty()) {
            return ImportResult.Error(
                "Save data PSP tidak valid (tidak ditemukan DATA.BIN atau PARAM.SFO)."
            )
        }

        val targetRoot = getPspSavedataDir(savesDir)
        var importedCount = 0
        var importedBytes = 0L
        var lastFolderName = ""
        var rejectedOtherId: String? = null

        for (srcDir in markerParents) {
            val isRootFlat = srcDir.canonicalPath == tempRoot.canonicalPath
            val rawFolderName = if (isRootFlat) {
                inferSaveFolderName(srcDir, sourceLabel, preferredRegionId)
            } else {
                sanitizeSegment(srcDir.name)
            }

            val upperName = rawFolderName.uppercase().replace(Regex("[^A-Z0-9]"), "")
            val isAllowedId = ALLOWED_ID_PREFIXES.any { upperName.startsWith(it) }
            val looksLikeOtherPspGame = PSP_ID_REGEX.containsMatchIn(upperName) && !isAllowedId

            // If folder has no game ID at all, check PARAM.SFO inside it
            val resolvedName = when {
                isAllowedId -> rawFolderName
                looksLikeOtherPspGame -> {
                    rejectedOtherId = rawFolderName
                    continue
                }
                else -> {
                    val sfoId = readSfoSaveId(File(srcDir, "PARAM.SFO"))
                    val sfoUpper = sfoId?.uppercase()?.replace(Regex("[^A-Z0-9]"), "").orEmpty()
                    when {
                        ALLOWED_ID_PREFIXES.any { sfoUpper.startsWith(it) } -> sfoId!!
                        PSP_ID_REGEX.containsMatchIn(sfoUpper) -> {
                            rejectedOtherId = sfoId
                            continue
                        }
                        else -> inferSaveFolderName(srcDir, sourceLabel, preferredRegionId)
                    }
                }
            }

            val safeFolder = sanitizeSegment(resolvedName).ifBlank { preferredRegionId }
            val destDir = File(targetRoot, safeFolder)
            if (destDir.exists()) destDir.deleteRecursively()
            destDir.mkdirs()

            val files = srcDir.listFiles()?.filter { it.isFile } ?: emptyList()
            if (files.isEmpty()) continue
            for (f in files) {
                val destFile = File(destDir, sanitizeSegment(f.name))
                f.copyTo(destFile, overwrite = true)
                importedBytes += destFile.length()
            }
            importedCount++
            lastFolderName = safeFolder
        }

        if (importedCount == 0) {
            return if (rejectedOtherId != null) {
                ImportResult.Error(
                    "Save data '$rejectedOtherId' bukan milik LEGO Star Wars III PSP (hanya ULUS10531 / ULES01446)."
                )
            } else {
                ImportResult.Error("Tidak ada folder save LEGO Star Wars III yang cocok ditemukan.")
            }
        }

        val summary = if (importedCount == 1) lastFolderName else "$importedCount slot ($lastFolderName)"
        return ImportResult.Success(summary, importedBytes)
    }

    private fun inferSaveFolderName(srcDir: File, sourceLabel: String, preferredRegionId: String): String {
        val sfoId = readSfoSaveId(File(srcDir, "PARAM.SFO"))
        if (!sfoId.isNullOrBlank()) {
            val clean = sfoId.uppercase().replace(Regex("[^A-Z0-9]"), "")
            if (ALLOWED_ID_PREFIXES.any { clean.startsWith(it) }) return sfoId
        }
        val upperSrc = sourceLabel.uppercase().replace(Regex("[^A-Z0-9]"), "")
        if (upperSrc.contains("ULES01446")) return "ULES01446"
        if (upperSrc.contains("ULUS10531")) return "ULUS10531"
        return preferredRegionId
    }

    private fun readSfoSaveId(sfoFile: File): String? {
        if (!sfoFile.exists() || sfoFile.length() < 20L || sfoFile.length() > 256L * 1024L) return null
        return try {
            val data = sfoFile.readBytes()
            if (data[0] != 0.toByte() || data[1] != 'P'.code.toByte() || data[2] != 'S'.code.toByte() || data[3] != 'F'.code.toByte()) {
                return null
            }
            val keyTableStart = leU32(data, 8)
            val dataTableStart = leU32(data, 12)
            val count = leU32(data, 16).coerceIn(0, 128)
            var found: String? = null
            for (i in 0 until count) {
                val base = 20 + i * 16
                if (base + 16 > data.size) break
                val keyOff = (data[base].toInt() and 0xFF) or ((data[base + 1].toInt() and 0xFF) shl 8)
                val dataLen = leU32(data, base + 4)
                val dataOff = leU32(data, base + 12)
                val kPos = keyTableStart + keyOff
                val dPos = dataTableStart + dataOff
                if (kPos < 0 || kPos >= data.size || dPos < 0 || dPos >= data.size) continue
                val key = readCString(data, kPos)
                if (key == "SAVEDATA_DIRECTORY" || key == "DISC_ID") {
                    val end = (dPos + dataLen).coerceAtMost(data.size)
                    val value = String(data, dPos, (end - dPos).coerceAtLeast(0), Charsets.UTF_8)
                        .substringBefore('\u0000')
                        .trim()
                    if (value.isNotBlank()) {
                        found = value
                        if (key == "SAVEDATA_DIRECTORY") return value
                    }
                }
            }
            found
        } catch (_: Exception) {
            null
        }
    }

    private fun leU32(b: ByteArray, off: Int): Int {
        return (b[off].toInt() and 0xFF) or
            ((b[off + 1].toInt() and 0xFF) shl 8) or
            ((b[off + 2].toInt() and 0xFF) shl 16) or
            ((b[off + 3].toInt() and 0xFF) shl 24)
    }

    private fun readCString(b: ByteArray, off: Int): String {
        var end = off
        while (end < b.size && b[end] != 0.toByte()) end++
        return String(b, off, end - off, Charsets.UTF_8)
    }

    private fun sanitizeZipEntryPath(raw: String): String? {
        val norm = raw.replace('\\', '/').trimStart('/')
        if (norm.isBlank()) return null
        val parts = norm.split('/').filter { it.isNotBlank() && it != "." }
        if (parts.isEmpty() || parts.any { it == ".." }) return null
        return parts.joinToString("/") { sanitizeSegment(it) }
    }

    private fun sanitizeSegment(name: String): String {
        return name.replace(Regex("[^a-zA-Z0-9._ -]"), "_").trim()
    }

    private fun regionLabelFor(folderName: String): String {
        val clean = folderName.uppercase().replace(Regex("[^A-Z0-9]"), "")
        return when {
            clean.startsWith("ULUS10531") -> "USA (ULUS-10531)"
            clean.startsWith("ULES01446") -> "EUR (ULES-01446)"
            else -> "PSP Save"
        }
    }
}
