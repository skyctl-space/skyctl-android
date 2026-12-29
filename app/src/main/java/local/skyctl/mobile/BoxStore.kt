package local.skyctl.mobile

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

data class SavedBox(val id: String, val name: String, val addresses: List<String>)

/** The remembered boxes, in one small file. No password, key or pairing code is ever in it. Main thread only. */
class BoxStore(private val file: File) {
    var boxes: List<SavedBox> = emptyList()
        private set
    /** Something in the file could not be read; the file was kept beside the new one. */
    var damaged = false
    /** Why the last change could not be stored: the person would otherwise lose boxes without knowing. */
    var failure: String? = null

    init {
        if (file.exists()) try {
            val text = file.readText()
            // the first builds wrote the bare list
            val all = if (text.trimStart().startsWith("[")) JSONArray(text) else JSONObject(text).getJSONArray("boxes")
            boxes = List(all.length()) { read(all.optJSONObject(it)) }.filterNotNull()
            damaged = boxes.size < all.length()
        } catch (_: Exception) { damaged = true }
        if (damaged) {
            try { file.copyTo(File(file.path + ".damaged-" + System.currentTimeMillis())) } catch (_: Exception) { /* the list matters more than the copy */ }
            save()
        }
    }

    /** One box, or null for one that cannot be read: it must not take the others with it. */
    private fun read(o: JSONObject?): SavedBox? = try {
        val a = o!!.getJSONArray("addresses")
        SavedBox(o.getString("id"), o.getString("name"), List(a.length()) { a.getString(it) })
    } catch (_: Exception) { null }

    fun box(id: String) = boxes.find { it.id == id }

    /** Remembers that this box answered at this address. */
    fun remember(id: String, name: String, address: String) {
        val old = box(id)
        val new = SavedBox(id, name, ((old?.addresses ?: emptyList()) + address).distinct())
        if (new == old) return
        boxes = if (old == null) boxes + new else boxes.map { if (it.id == id) new else it }
        save()
    }

    fun forget(id: String) { boxes = boxes.filter { it.id != id }; save() }

    /** The last address stays: a box without one could never be opened again. */
    fun forget(id: String, address: String): Boolean {
        val old = box(id) ?: return false
        if (old.addresses.size < 2 || address !in old.addresses) return false
        boxes = boxes.map { if (it.id == id) it.copy(addresses = it.addresses - address) else it }
        save()
        return true
    }

    private fun save() {
        failure = try {
            val all = JSONArray()
            boxes.forEach { all.put(JSONObject().put("id", it.id).put("name", it.name).put("addresses", JSONArray(it.addresses))) }
            // written beside it first, so a full disk or a crash cannot leave half a file
            val next = File(file.path + ".new")
            FileOutputStream(next).use { it.write(JSONObject().put("version", 1).put("boxes", all).toString().toByteArray()); it.fd.sync() }
            Files.move(next.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            null
        } catch (e: Exception) { e.localizedMessage ?: e.toString() }
    }
}
