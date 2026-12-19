package com.securedoc.scanner.data

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.securedoc.scanner.data.db.AppDatabase
import com.securedoc.scanner.data.model.Document
import com.securedoc.scanner.data.model.Page
import com.securedoc.scanner.data.model.PageFilter
import com.securedoc.scanner.data.model.ScanProfile
import com.securedoc.scanner.data.model.SecureItem
import com.securedoc.scanner.data.model.SecureKind
import com.securedoc.scanner.R
import com.securedoc.scanner.security.EncryptedFileStore
import com.securedoc.scanner.ui.UserError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class WrongPasswordException : UserError(R.string.backup_error_password)
class NotABackupException : UserError(R.string.backup_error_not_backup)

data class RestoreReport(val imported: Int, val skipped: Int)

/**
 * Sauvegarde complète dans un seul fichier, chiffré par un mot de passe choisi par l'utilisateur.
 *
 * Format : en-tête « SDBK » + version, sel (16 o), itérations PBKDF2, préfixe de nonce (4 o),
 * puis une suite de blocs AES-256-GCM de 64 Ko au plus. Chaque bloc porte un drapeau « dernier »
 * authentifié : un fichier tronqué ou modifié est refusé.
 * Contenu déchiffré : une archive ZIP avec manifest.json (documents, pages, texte reconnu,
 * coffre-fort) et les images des pages.
 * Le fichier n'est écrit qu'à l'emplacement choisi par l'utilisateur ; rien n'est envoyé ailleurs.
 */
class BackupManager(
    private val context: Context,
    private val db: AppDatabase,
    private val store: EncryptedFileStore,
) {

    suspend fun backup(target: Uri, password: CharArray): Int = withContext(Dispatchers.IO) {
        val documents = db.documentDao().all()
        val categories = db.categoryDao().observeAll().first().associate { it.id to it.name }
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val key = deriveKey(password, salt, ITERATIONS)

        val out = context.contentResolver.openOutputStream(target, "wt") ?: throw UserError(R.string.error_write_failed)
        out.use { raw ->
            val header = DataOutputStream(raw)
            header.write(MAGIC)
            header.writeByte(VERSION)
            header.write(salt)
            header.writeInt(ITERATIONS)
            val noncePrefix = ByteArray(4).also { SecureRandom().nextBytes(it) }
            header.write(noncePrefix)
            header.flush()

            ZipOutputStream(ChunkedEncryptOutputStream(raw, key, noncePrefix)).use { zip ->
                zip.setLevel(java.util.zip.Deflater.BEST_SPEED) // les JPEG sont déjà compressés
                val docsJson = JSONArray()
                val files = mutableListOf<Pair<String, Page>>()
                for (doc in documents) {
                    val pagesJson = JSONArray()
                    db.pageDao().list(doc.id).forEach { page ->
                        val name = "pages/${files.size}.jpg"
                        files += name to page
                        pagesJson.put(
                            JSONObject()
                                .put("file", name)
                                .put("filter", page.filter.name)
                                .put("rotation", page.rotation)
                                .put("width", page.width)
                                .put("height", page.height)
                                .put("ocrText", page.ocrText ?: JSONObject.NULL)
                        )
                    }
                    val secure = db.secureItemDao().forDocument(doc.id)?.let {
                        JSONObject()
                            .put("kind", it.kind.name)
                            .put("holderName", it.holderName ?: JSONObject.NULL)
                            .put("expiresAt", it.expiresAt ?: JSONObject.NULL)
                            .put("note", it.note ?: JSONObject.NULL)
                            .put("addedAt", it.addedAt)
                    }
                    docsJson.put(
                        JSONObject()
                            .put("name", doc.name)
                            .put("profile", doc.profile.name)
                            .put("category", doc.categoryId?.let(categories::get) ?: JSONObject.NULL)
                            .put("createdAt", doc.createdAt)
                            .put("updatedAt", doc.updatedAt)
                            .put("inVault", doc.inVault)
                            .put("secure", secure ?: JSONObject.NULL)
                            .put("pages", pagesJson)
                    )
                }
                val manifest = JSONObject()
                    .put("format", 1)
                    .put("app", "SecureDoc Scanner")
                    .put("createdAt", System.currentTimeMillis())
                    .put("documents", docsJson)

                zip.putNextEntry(ZipEntry(MANIFEST))
                zip.write(manifest.toString().toByteArray(Charsets.UTF_8))
                zip.closeEntry()

                for ((name, page) in files) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(store.read(store.fileFor(page.filePath)))
                    zip.closeEntry()
                }
            }
        }
        documents.size
    }

    suspend fun restore(source: Uri, password: CharArray): RestoreReport = withContext(Dispatchers.IO) {
        val input = context.contentResolver.openInputStream(source) ?: throw UserError(R.string.backup_error_open)
        val written = mutableMapOf<String, File>()
        try {
            val manifest: JSONObject = input.use { raw ->
                val header = DataInputStream(raw)
                val magic = ByteArray(4)
                try { header.readFully(magic) } catch (e: EOFException) { throw NotABackupException() }
                if (!magic.contentEquals(MAGIC) || header.readUnsignedByte() != VERSION) throw NotABackupException()
                val salt = ByteArray(16).also(header::readFully)
                val iterations = header.readInt()
                if (iterations !in 10_000..5_000_000) throw NotABackupException()
                val noncePrefix = ByteArray(4).also(header::readFully)
                val key = deriveKey(password, salt, iterations)

                var manifest: JSONObject? = null
                ZipInputStream(ChunkedDecryptInputStream(raw, key, noncePrefix)).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        when {
                            entry.name == MANIFEST ->
                                manifest = JSONObject(zip.readBytes().toString(Charsets.UTF_8))
                            entry.name.startsWith("pages/") && !entry.name.contains("..") -> {
                                val file = store.newPageFile()
                                store.write(file, zip.readBytes())
                                written[entry.name] = file
                            }
                        }
                        zip.closeEntry()
                    }
                }
                manifest ?: throw NotABackupException()
            }
            importManifest(manifest, written)
        } catch (e: Exception) {
            written.values.forEach(store::secureDelete)
            throw e
        }
    }

    private suspend fun importManifest(manifest: JSONObject, files: MutableMap<String, File>): RestoreReport {
        val existing = db.documentDao().all().map { it.name to it.createdAt }.toSet()
        var imported = 0
        var skipped = 0
        val docs = manifest.getJSONArray("documents")
        db.withTransaction {
            for (i in 0 until docs.length()) {
                val d = docs.getJSONObject(i)
                val pagesJson = d.getJSONArray("pages")
                val name = d.getString("name")
                val createdAt = d.getLong("createdAt")
                if ((name to createdAt) in existing) {
                    // Déjà présent sur ce téléphone : on garde la version actuelle.
                    for (p in 0 until pagesJson.length()) {
                        files.remove(pagesJson.getJSONObject(p).getString("file"))?.let(store::secureDelete)
                    }
                    skipped++
                    continue
                }
                val categoryId = d.optStringOrNull("category")?.let { db.categoryDao().byName(it)?.id }
                val docId = db.documentDao().insert(
                    Document(
                        name = name,
                        profile = enumOr(d.getString("profile"), ScanProfile.A4),
                        categoryId = categoryId,
                        createdAt = createdAt,
                        updatedAt = d.getLong("updatedAt"),
                        inVault = d.getBoolean("inVault"),
                    )
                )
                var position = 0
                for (p in 0 until pagesJson.length()) {
                    val pj = pagesJson.getJSONObject(p)
                    val file = files.remove(pj.getString("file")) ?: continue
                    db.pageDao().insert(
                        Page(
                            documentId = docId,
                            position = position++,
                            filePath = file.name,
                            filter = enumOr(pj.getString("filter"), PageFilter.COLOR),
                            rotation = pj.getInt("rotation"),
                            width = pj.getInt("width"),
                            height = pj.getInt("height"),
                            ocrText = pj.optStringOrNull("ocrText"),
                        )
                    )
                }
                d.optJSONObject("secure")?.let { s ->
                    db.secureItemDao().upsert(
                        SecureItem(
                            documentId = docId,
                            kind = enumOr(s.getString("kind"), SecureKind.OTHER),
                            holderName = s.optStringOrNull("holderName"),
                            expiresAt = if (s.isNull("expiresAt")) null else s.getLong("expiresAt"),
                            note = s.optStringOrNull("note"),
                            addedAt = s.getLong("addedAt"),
                        )
                    )
                }
                imported++
            }
        }
        // Images présentes dans le fichier mais non référencées : effacées.
        files.values.forEach(store::secureDelete)
        return RestoreReport(imported, skipped)
    }

    private fun deriveKey(password: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, iterations, 256)
        try {
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            return SecretKeySpec(bytes, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    companion object {
        const val EXTENSION = "sdbak"
        const val MIN_PASSWORD = 8
        private val MAGIC = byteArrayOf('S'.code.toByte(), 'D'.code.toByte(), 'B'.code.toByte(), 'K'.code.toByte())
        private const val VERSION = 1
        private const val ITERATIONS = 310_000
        private const val MANIFEST = "manifest.json"
    }
}

private fun JSONObject.optStringOrNull(key: String): String? = if (isNull(key)) null else optString(key)

private inline fun <reified T : Enum<T>> enumOr(name: String, default: T): T =
    enumValues<T>().firstOrNull { it.name == name } ?: default

private const val CHUNK = 64 * 1024

private fun nonce(prefix: ByteArray, counter: Long): ByteArray =
    ByteBuffer.allocate(12).put(prefix).putLong(counter).array()

/** Chiffre par blocs AES-GCM ; le dernier bloc est marqué (et authentifié) à la fermeture. */
private class ChunkedEncryptOutputStream(
    private val target: OutputStream,
    private val key: SecretKeySpec,
    private val noncePrefix: ByteArray,
) : FilterOutputStream(target) {
    private val buffer = ByteArrayOutputStream(CHUNK)
    private val out = DataOutputStream(target)
    private var counter = 0L
    private var closed = false

    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

    override fun write(b: ByteArray, off: Int, len: Int) {
        var offset = off
        var remaining = len
        while (remaining > 0) {
            if (buffer.size() == CHUNK) emit(last = false)
            val n = minOf(remaining, CHUNK - buffer.size())
            buffer.write(b, offset, n)
            offset += n
            remaining -= n
        }
    }

    private fun emit(last: Boolean) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, nonce(noncePrefix, counter++)))
        cipher.updateAAD(byteArrayOf(if (last) 1 else 0))
        val sealed = cipher.doFinal(buffer.toByteArray())
        buffer.reset()
        out.writeByte(if (last) 1 else 0)
        out.writeInt(sealed.size)
        out.write(sealed)
    }

    override fun flush() = out.flush()

    override fun close() {
        if (closed) return
        closed = true
        emit(last = true)
        out.flush()
        // Le flux sous-jacent est fermé par son propriétaire.
    }
}

private class ChunkedDecryptInputStream(
    source: InputStream,
    private val key: SecretKeySpec,
    private val noncePrefix: ByteArray,
) : InputStream() {
    private val input = DataInputStream(source)
    private var current = ByteArray(0)
    private var pos = 0
    private var counter = 0L
    private var finished = false

    private fun fill(): Boolean {
        while (pos >= current.size) {
            if (finished) return false
            val last = try { input.readUnsignedByte() } catch (e: EOFException) {
                throw UserError(R.string.backup_error_truncated)
            }
            val size = input.readInt()
            if (size !in 16..(CHUNK + 16)) throw NotABackupException()
            val sealed = ByteArray(size).also(input::readFully)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, nonce(noncePrefix, counter++)))
            cipher.updateAAD(byteArrayOf(last.toByte()))
            current = try { cipher.doFinal(sealed) } catch (e: AEADBadTagException) { throw WrongPasswordException() }
            pos = 0
            finished = last == 1
        }
        return true
    }

    override fun read(): Int = if (fill()) current[pos++].toInt() and 0xFF else -1

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (!fill()) return -1
        val n = minOf(len, current.size - pos)
        System.arraycopy(current, pos, b, off, n)
        pos += n
        return n
    }
}
