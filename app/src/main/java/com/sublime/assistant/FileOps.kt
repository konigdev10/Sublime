package com.sublime.assistant

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import org.json.JSONObject
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Opérations sur les fichiers, UNIQUEMENT à l'intérieur du dossier choisi par l'utilisateur
 * (accès « Storage Access Framework » : aucune permission de stockage large).
 * La suppression passe par une corbeille interne ; seule « vide la corbeille » supprime pour de bon.
 */
class FileOps(
    private val ctx: Context,
    private val prefs: Prefs,
    private val cancel: AtomicBoolean
) {
    companion object {
        const val TRASH = ".Sublime_corbeille"
        private val TEXT_EXT = setOf(
            "txt", "md", "csv", "json", "log", "xml", "html", "htm", "js", "py", "java", "kt",
            "ini", "cfg", "conf", "yml", "yaml", "tex", "srt"
        )
        private val CATEGORIES = mapOf(
            "Images" to setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "bmp"),
            "Documents" to setOf("pdf", "doc", "docx", "txt", "odt", "xls", "xlsx", "ppt", "pptx", "csv", "md"),
            "Videos" to setOf("mp4", "mkv", "avi", "mov", "3gp", "webm"),
            "Audio" to setOf("mp3", "wav", "m4a", "ogg", "aac", "flac", "opus", "amr"),
            "Archives" to setOf("zip", "rar", "7z", "tar", "gz"),
            "Applications" to setOf("apk")
        )
    }

    private class Node(val file: DocumentFile, val parent: DocumentFile?, val segs: List<String>)

    /* ---------- utilitaires ---------- */

    private fun fold(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase(Locale.ROOT)

    private fun check() {
        if (cancel.get()) throw OpError("Arrêt demandé : opération interrompue.")
    }

    private fun size(bytes: Long): String = when {
        bytes < 1024L -> "$bytes o"
        bytes < 1024L * 1024L -> (bytes / 1024L).toString() + " Ko"
        else -> String.format(Locale.FRANCE, "%.1f Mo", bytes / 1048576.0)
    }

    private fun label(path: String): String = if (path.isBlank()) "dossier de travail" else path

    private fun ext(name: String): String =
        if (name.contains('.')) name.substring(name.lastIndexOf('.') + 1).lowercase(Locale.ROOT) else ""

    private fun isText(name: String): Boolean = ext(name) in TEXT_EXT

    private fun mimeFor(name: String): String = when (ext(name)) {
        "txt" -> "text/plain"
        "md" -> "text/markdown"
        "csv" -> "text/csv"
        "json" -> "application/json"
        "html", "htm" -> "text/html"
        else -> "application/octet-stream"
    }

    private fun validateName(name: String) {
        val n = name.trim()
        if (n.isEmpty()) throw OpError("Le nom est vide.")
        if (n.length > 120) throw OpError("Le nom est trop long.")
        if (n == "." || n == "..") throw OpError("Nom non autorisé.")
        if (n.contains('/') || n.contains('\\')) throw OpError("Le nom ne peut pas contenir « / ».")
        if (n == TRASH) throw OpError("Ce nom est réservé à la corbeille de Sublime.")
    }

    private fun stamp(): String = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date())

    private fun segs(path: String): List<String> {
        val out = ArrayList<String>()
        for (raw in path.replace('\\', '/').split('/')) {
            val s = raw.trim()
            if (s.isEmpty() || s == ".") continue
            if (s == "..") throw OpError("Chemin non autorisé : « .. ».")
            out.add(s)
        }
        return out
    }

    private fun root(): DocumentFile {
        val uriStr = prefs.folderUri()
            ?: throw OpError("Aucun dossier de travail choisi. Dis « choisis le dossier de travail » (ou ouvre Réglages).")
        val uri = Uri.parse(uriStr)
        val granted = ctx.contentResolver.persistedUriPermissions.any {
            it.uri == uri && it.isReadPermission && it.isWritePermission
        }
        if (!granted) {
            throw OpError("L'accès au dossier de travail a expiré. Dis « choisis le dossier de travail » pour le choisir de nouveau.")
        }
        val r = DocumentFile.fromTreeUri(ctx, uri)
        if (r == null || !r.exists() || !r.isDirectory) {
            throw OpError("Le dossier de travail est introuvable. Choisis-le de nouveau.")
        }
        return r
    }

    private fun child(dir: DocumentFile, name: String): DocumentFile? {
        val list = dir.listFiles()
        for (c in list) if (c.name == name) return c
        val f = fold(name)
        for (c in list) {
            val n = c.name ?: continue
            if (fold(n) == f) return c
        }
        return null
    }

    private fun find(root: DocumentFile, path: String): Node? {
        var parent: DocumentFile? = null
        var cur: DocumentFile = root
        val done = ArrayList<String>()
        for (s in segs(path)) {
            check()
            if (!cur.isDirectory) return null
            val c = child(cur, s) ?: return null
            parent = cur
            cur = c
            done.add(c.name ?: s)
        }
        return Node(cur, parent, done)
    }

    private fun need(root: DocumentFile, path: String): Node =
        find(root, path) ?: throw OpError("Introuvable : « $path ».")

    private fun needDir(root: DocumentFile, path: String): Node {
        val n = need(root, path)
        if (!n.file.isDirectory) throw OpError("« $path » n'est pas un dossier.")
        return n
    }

    private fun trashDir(root: DocumentFile, create: Boolean): DocumentFile? =
        child(root, TRASH) ?: if (create) root.createDirectory(TRASH) else null

    private fun isInside(inner: List<String>, outer: List<String>): Boolean {
        if (inner.size < outer.size) return false
        for (i in outer.indices) if (fold(inner[i]) != fold(outer[i])) return false
        return true
    }

    private fun readText(f: DocumentFile): String {
        val bytes = ctx.contentResolver.openInputStream(f.uri)?.use { it.readBytes() }
            ?: throw OpError("Impossible de lire « ${f.name} ».")
        return String(bytes, Charsets.UTF_8)
    }

    private fun writeText(f: DocumentFile, text: String) {
        val ok = ctx.contentResolver.openOutputStream(f.uri, "wt")?.use {
            it.write(text.toByteArray(Charsets.UTF_8))
            true
        }
        if (ok != true) throw OpError("Impossible d'écrire dans « ${f.name} ».")
    }

    private fun copyFile(src: DocumentFile, dstDir: DocumentFile, name: String) {
        val nf = dstDir.createFile(src.type ?: "application/octet-stream", name)
            ?: throw OpError("Impossible de créer « $name ».")
        val ins = ctx.contentResolver.openInputStream(src.uri) ?: throw OpError("Impossible de lire « ${src.name} ».")
        ins.use { input ->
            val out = ctx.contentResolver.openOutputStream(nf.uri, "wt") ?: throw OpError("Impossible d'écrire « $name ».")
            out.use { output ->
                val buf = ByteArray(65536)
                while (true) {
                    check()
                    val n = input.read(buf)
                    if (n < 0) break
                    output.write(buf, 0, n)
                }
            }
        }
    }

    private fun copyTree(src: DocumentFile, dstDir: DocumentFile) {
        val name = src.name ?: throw OpError("Nom illisible.")
        if (src.isDirectory) {
            val nd = dstDir.createDirectory(name) ?: throw OpError("Impossible de créer le dossier « $name ».")
            for (c in src.listFiles()) {
                check()
                copyTree(c, nd)
            }
        } else {
            copyFile(src, dstDir, name)
        }
    }

    private fun deleteTree(f: DocumentFile): Boolean {
        if (f.isDirectory) for (c in f.listFiles()) {
            check()
            deleteTree(c)
        }
        return f.delete()
    }

    private fun moveInto(src: Node, dst: DocumentFile) {
        val parent = src.parent ?: throw OpError("Impossible de déplacer le dossier de travail lui-même.")
        val name = src.file.name ?: throw OpError("Nom illisible.")
        if (child(dst, name) != null) throw OpError("« $name » existe déjà dans le dossier de destination.")
        var moved = false
        try {
            moved = DocumentsContract.moveDocument(ctx.contentResolver, src.file.uri, parent.uri, dst.uri) != null
        } catch (e: Exception) {
            moved = false
        }
        if (!moved) {
            // Repli : copie, puis suppression de l'original seulement si la copie a réussi.
            copyTree(src.file, dst)
            if (!deleteTree(src.file)) {
                throw OpError("« $name » a été copié mais l'original n'a pas pu être supprimé.")
            }
        }
    }

    private fun backupToTrash(root: DocumentFile, f: DocumentFile) {
        val t = trashDir(root, true) ?: throw OpError("Impossible de créer la corbeille.")
        copyFile(f, t, stamp() + "_" + (f.name ?: "fichier"))
    }

    /* ---------- dossier de travail ---------- */

    /** Appelé par l'activité après le choix du dossier. Renvoie le nom du dossier. */
    fun adopt(uri: Uri): String {
        val old = prefs.folderUri()
        ctx.contentResolver.takePersistableUriPermission(
            uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
        if (old != null && old != uri.toString()) {
            try {
                ctx.contentResolver.releasePersistableUriPermission(
                    Uri.parse(old), Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (e: Exception) {
                // sans importance
            }
        }
        val d = DocumentFile.fromTreeUri(ctx, uri)
        val name = d?.name ?: "dossier"
        prefs.setFolder(uri.toString(), name)
        return name
    }

    fun info(): String {
        val n = prefs.folderName()
        return if (prefs.folderUri() == null || n.isEmpty())
            "Aucun dossier de travail choisi. Dis « choisis le dossier de travail »."
        else
            "Dossier de travail : « $n ». Je ne touche à rien en dehors de ce dossier."
    }

    /* ---------- actions ---------- */

    fun list(p: JSONObject): String {
        val r = root()
        val path = p.optString("path", "")
        val dir = needDir(r, path)
        val kids = dir.file.listFiles()
            .filter { !(path.isBlank() && it.name == TRASH) }
            .sortedWith(compareBy<DocumentFile>({ !it.isDirectory }, { fold(it.name ?: "") }))
        if (kids.isEmpty()) return "« ${label(path)} » est vide."
        val sb = StringBuilder("« ${label(path)} » — ${kids.size} élément(s) :\n")
        for (k in kids.take(60)) {
            check()
            sb.append("• ").append(k.name ?: "?")
            if (k.isDirectory) sb.append("/") else sb.append(" (").append(size(k.length())).append(")")
            sb.append("\n")
        }
        if (kids.size > 60) sb.append("… et ").append(kids.size - 60).append(" autre(s).")
        return sb.toString().trimEnd()
    }

    fun mkdir(p: JSONObject): String {
        val r = root()
        val sg = segs(p.optString("path", ""))
        if (sg.isEmpty()) throw OpError("Donne un nom de dossier.")
        val name = sg.last()
        validateName(name)
        val parent = needDir(r, sg.dropLast(1).joinToString("/"))
        if (child(parent.file, name) != null) throw OpError("« $name » existe déjà.")
        parent.file.createDirectory(name) ?: throw OpError("Impossible de créer le dossier « $name ».")
        return "Dossier créé : " + sg.joinToString("/") + "."
    }

    fun rename(p: JSONObject): String {
        val r = root()
        val n = need(r, p.optString("path", ""))
        val parent = n.parent ?: throw OpError("Je ne renomme pas le dossier de travail lui-même.")
        var newName = p.optString("newName", "").trim()
        validateName(newName)
        val oldName = n.file.name ?: ""
        if (n.file.isFile && !newName.contains('.') && oldName.contains('.')) {
            newName += oldName.substring(oldName.lastIndexOf('.'))
        }
        if (newName == oldName) throw OpError("Le nouveau nom est identique à l'ancien.")
        val clash = child(parent, newName)
        if (clash != null && clash.uri != n.file.uri) throw OpError("« $newName » existe déjà dans ce dossier.")
        if (!n.file.renameTo(newName)) throw OpError("Android a refusé de renommer « $oldName ».")
        return "Renommé : $oldName → $newName."
    }

    fun move(p: JSONObject): String {
        val r = root()
        val src = need(r, p.optString("path", ""))
        val parent = src.parent ?: throw OpError("Je ne déplace pas le dossier de travail lui-même.")
        val dst = needDir(r, p.optString("dest", ""))
        val name = src.file.name ?: "?"
        if (dst.file.uri == parent.uri) throw OpError("« $name » est déjà dans ce dossier.")
        if (src.file.isDirectory && isInside(dst.segs, src.segs)) {
            throw OpError("Je ne peux pas déplacer un dossier à l'intérieur de lui-même.")
        }
        moveInto(src, dst.file)
        return "Déplacé : $name → " + label(dst.segs.joinToString("/")) + "."
    }

    fun copy(p: JSONObject): String {
        val r = root()
        val src = need(r, p.optString("path", ""))
        if (src.parent == null) throw OpError("Je ne copie pas le dossier de travail lui-même.")
        val dst = needDir(r, p.optString("dest", ""))
        val name = src.file.name ?: "?"
        if (src.file.isDirectory && isInside(dst.segs, src.segs)) {
            throw OpError("Je ne peux pas copier un dossier à l'intérieur de lui-même.")
        }
        if (child(dst.file, name) != null) throw OpError("« $name » existe déjà dans le dossier de destination.")
        copyTree(src.file, dst.file)
        return "Copié : $name → " + label(dst.segs.joinToString("/")) + "."
    }

    fun trash(p: JSONObject): String {
        val r = root()
        val n = need(r, p.optString("path", ""))
        if (n.parent == null) throw OpError("Je ne supprime pas le dossier de travail.")
        if (n.segs.isNotEmpty() && n.segs[0] == TRASH) {
            throw OpError("C'est déjà dans la corbeille. Dis « vide la corbeille » pour supprimer pour de bon.")
        }
        val t = trashDir(r, true) ?: throw OpError("Impossible de créer la corbeille.")
        val orig = n.file.name ?: "?"
        if (child(t, orig) != null) {
            if (!n.file.renameTo(stamp() + "_" + orig)) throw OpError("Un élément du même nom est déjà dans la corbeille.")
        }
        moveInto(n, t)
        return "Mis à la corbeille : $orig. Pour le récupérer : « restaure $orig »."
    }

    fun emptyTrash(): String {
        val r = root()
        val t = trashDir(r, false)
        if (t == null) return "La corbeille est déjà vide."
        val kids = t.listFiles()
        if (kids.isEmpty()) return "La corbeille est déjà vide."
        var n = 0
        for (c in kids) {
            check()
            if (deleteTree(c)) n++
        }
        return "Corbeille vidée : $n élément(s) supprimé(s) définitivement."
    }

    fun restore(p: JSONObject): String {
        val r = root()
        val name = p.optString("name", "").trim()
        if (name.isEmpty()) throw OpError("Dis-moi quel élément restaurer.")
        val t = trashDir(r, false) ?: throw OpError("La corbeille est vide.")
        val kids = t.listFiles()
        val f = fold(name)
        var hit: DocumentFile? = null
        for (k in kids) if (fold(k.name ?: "") == f) { hit = k; break }
        if (hit == null) for (k in kids) if (fold(k.name ?: "").endsWith("_$f")) { hit = k; break }
        val found = hit ?: throw OpError("Introuvable dans la corbeille : « $name ».")
        val nm = found.name ?: name
        val orig = Regex("^\\d{8}-\\d{6}_(.+)$").find(nm)?.groupValues?.get(1) ?: nm
        if (child(r, orig) != null) throw OpError("« $orig » existe déjà dans le dossier de travail.")
        if (orig != nm && !found.renameTo(orig)) throw OpError("Impossible de remettre le nom d'origine.")
        moveInto(Node(found, t, listOf(TRASH, orig)), r)
        return "Restauré à la racine du dossier de travail : $orig."
    }

    fun read(p: JSONObject): String {
        val r = root()
        val path = p.optString("path", "")
        val n = need(r, path)
        if (!n.file.isFile) throw OpError("« $path » n'est pas un fichier.")
        val name = n.file.name ?: path
        if (!isText(name)) throw OpError("Je ne lis que les fichiers texte (.txt, .md, .csv, .json…).")
        if (n.file.length() > 200_000L) throw OpError("Ce fichier est trop gros pour être lu ici.")
        val text = readText(n.file)
        if (text.isBlank()) return "« $name » est vide."
        return "Contenu de $name :\n" + text.take(3000) + (if (text.length > 3000) "\n[… coupé]" else "")
    }

    fun write(p: JSONObject): String {
        val r = root()
        val sg = segs(p.optString("path", ""))
        if (sg.isEmpty()) throw OpError("Donne un nom de fichier.")
        var name = sg.last()
        validateName(name)
        if (!name.contains('.')) name += ".txt"
        val text = p.optString("text", "")
        if (text.length > 100_000) throw OpError("Le texte est trop long.")
        val parent = needDir(r, sg.dropLast(1).joinToString("/"))
        val existing = child(parent.file, name)
        val mode = p.optString("mode", "append")
        if (mode == "create") {
            if (existing != null) {
                throw OpError("« $name » existe déjà. Pour y ajouter du texte : « écris dans $name : … ».")
            }
            val f = parent.file.createFile(mimeFor(name), name) ?: throw OpError("Impossible de créer « $name ».")
            if (text.isNotEmpty()) writeText(f, text + "\n")
            return "Fichier créé : " + (sg.dropLast(1) + name).joinToString("/") + "."
        }
        if (existing == null) {
            val f = parent.file.createFile(mimeFor(name), name) ?: throw OpError("Impossible de créer « $name ».")
            writeText(f, text + "\n")
            return "Fichier créé et texte écrit : $name."
        }
        if (!existing.isFile) throw OpError("« $name » est un dossier.")
        if (!isText(name)) throw OpError("Je n'écris que dans des fichiers texte (.txt, .md, .csv…).")
        if (existing.length() > 1_000_000L) throw OpError("Ce fichier est trop gros pour être modifié ici.")
        val old = readText(existing)
        val sep = if (old.isEmpty() || old.endsWith("\n")) "" else "\n"
        writeText(existing, old + sep + text + "\n")
        return "Ajouté à $name."
    }

    fun replace(p: JSONObject): String {
        val r = root()
        val path = p.optString("path", "")
        val from = p.optString("from", "")
        val to = p.optString("to", "")
        val dry = p.optBoolean("dry", false)
        if (from.isEmpty()) throw OpError("Dis-moi quel texte remplacer.")
        val n = need(r, path)
        if (!n.file.isFile) throw OpError("« $path » n'est pas un fichier.")
        val name = n.file.name ?: path
        if (!isText(name)) throw OpError("Je ne modifie que les fichiers texte.")
        if (n.file.length() > 1_000_000L) throw OpError("Ce fichier est trop gros pour être modifié ici.")
        val text = readText(n.file)
        val count = text.split(from).size - 1
        if (count == 0) throw OpError("« $from » n'apparaît pas dans $name.")
        if (dry) {
            return "$count remplacement(s) de « $from » par « $to » dans $name.\nUne copie de l'original sera gardée dans la corbeille."
        }
        backupToTrash(r, n.file)
        writeText(n.file, text.replace(from, to))
        return "$count remplacement(s) faits dans $name. L'ancienne version est dans la corbeille (« restaure $name » pour la récupérer)."
    }

    fun find(p: JSONObject): String {
        val r = root()
        val q = fold(p.optString("query", "").trim())
        if (q.isEmpty()) throw OpError("Dis-moi quoi chercher.")
        val start = needDir(r, p.optString("path", ""))
        val out = ArrayList<String>()
        var visited = 0

        fun walk(dir: DocumentFile, rel: String, depth: Int) {
            if (depth > 6) return
            for (c in dir.listFiles()) {
                check()
                visited++
                if (visited > 5000 || out.size >= 30) return
                val nm = c.name ?: continue
                if (rel.isEmpty() && nm == TRASH) continue
                val relPath = if (rel.isEmpty()) nm else "$rel/$nm"
                if (fold(nm).contains(q)) out.add(if (c.isDirectory) "$relPath/" else relPath)
                if (c.isDirectory) walk(c, relPath, depth + 1)
            }
        }

        walk(start.file, start.segs.joinToString("/"), 0)
        if (out.isEmpty()) return "Rien trouvé pour « ${p.optString("query")} »."
        return "Trouvé (" + out.size + (if (out.size >= 30) "+" else "") + ") :\n" + out.joinToString("\n") { "• $it" }
    }

    private fun category(name: String): String? {
        val e = ext(name)
        for ((cat, set) in CATEGORIES) if (e in set) return cat
        return null
    }

    fun organize(p: JSONObject): String {
        val r = root()
        val dir = needDir(r, p.optString("path", ""))
        val dry = p.optBoolean("dry", false)
        val cats = LinkedHashMap<String, MutableList<DocumentFile>>()
        for (f in dir.file.listFiles()) {
            check()
            if (!f.isFile) continue
            val nm = f.name ?: continue
            val cat = category(nm) ?: continue
            cats.getOrPut(cat) { ArrayList() }.add(f)
        }
        if (cats.isEmpty()) {
            return "Rien à ranger : aucun fichier reconnu (images, documents, vidéos, audio, archives) directement dans « ${label(dir.segs.joinToString("/"))} »."
        }
        val total = cats.values.sumOf { it.size }
        if (dry) {
            val sb = StringBuilder("Je vais ranger $total fichier(s) dans des sous-dossiers :\n")
            for ((cat, list) in cats) sb.append("• ").append(cat).append(" : ").append(list.size).append("\n")
            sb.append("Les dossiers et les fichiers de type inconnu ne bougent pas.")
            return sb.toString()
        }
        var moved = 0
        var skipped = 0
        for ((cat, list) in cats) {
            val dest = child(dir.file, cat) ?: dir.file.createDirectory(cat) ?: throw OpError("Impossible de créer le dossier « $cat ».")
            for (f in list) {
                check()
                val nm = f.name ?: continue
                if (child(dest, nm) != null) { skipped++; continue }
                moveInto(Node(f, dir.file, emptyList()), dest)
                moved++
            }
        }
        return "Rangement terminé : $moved fichier(s) déplacé(s)" + (if (skipped > 0) ", $skipped ignoré(s) (même nom déjà présent)." else ".")
    }

    fun batchRename(p: JSONObject): String {
        val r = root()
        val dir = needDir(r, p.optString("path", ""))
        val extL = fold(p.optString("ext", "")).trimStart('.')
        val prefix = p.optString("prefix", "").trim()
        val dry = p.optBoolean("dry", false)
        if (extL.isEmpty()) throw OpError("Dis-moi quelle extension (par exemple .jpg).")
        validateName(prefix)
        val all = dir.file.listFiles()
        val files = all.filter { it.isFile && fold(it.name ?: "").endsWith(".$extL") }
            .sortedBy { fold(it.name ?: "") }
        if (files.isEmpty()) throw OpError("Aucun fichier .$extL dans « ${label(dir.segs.joinToString("/"))} ».")
        val digits = maxOf(3, files.size.toString().length)
        val taken = HashSet<String>()
        for (f in all) { val nm = f.name; if (nm != null) taken.add(fold(nm)) }
        val plan = ArrayList<Pair<DocumentFile, String>>()
        var i = 1
        for (f in files) {
            var candidate: String
            do {
                candidate = prefix + "_" + i.toString().padStart(digits, '0') + "." + extL
                i++
            } while (taken.contains(fold(candidate)))
            taken.add(fold(candidate))
            plan.add(Pair(f, candidate))
        }
        if (dry) {
            val sb = StringBuilder("Je vais renommer ${plan.size} fichier(s) :\n")
            for ((f, nn) in plan.take(5)) sb.append("• ").append(f.name ?: "?").append(" → ").append(nn).append("\n")
            if (plan.size > 5) sb.append("… et ").append(plan.size - 5).append(" autre(s).")
            return sb.toString().trimEnd()
        }
        var done = 0
        for ((f, nn) in plan) {
            check()
            if (f.renameTo(nn)) done++
        }
        return "Renommage en série terminé : $done/${plan.size} fichier(s)."
    }
}
