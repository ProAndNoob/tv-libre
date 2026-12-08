package com.tvlibre.app

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * La méthode VLC dans TV Libre :
 *  1. créer une playlist,
 *  2. ajouter un fichier, un dossier entier de vidéos ou un lien (flux IPTV),
 *  3. glisser-déposer pour l'ordre (ou OK → Déplacer → ▲ ▼ à la télécommande),
 *  4. « Enregistrer .m3u » : choisir l'endroit et le nom (ex. Mes_Chaines_Sport.m3u).
 * Tout est aussi gardé dans l'appli (« Mes playlists » 📝), jamais effacé par une mise à jour.
 */
class PlaylistEditorActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_NAME = "name"
        /** Résultat : nom de la playlist à afficher dans l'écran principal. */
        const val RESULT_SHOW = "show"
    }

    private lateinit var store: MadePlaylists
    private lateinit var name: String
    private val items = mutableListOf<Channel>()
    private lateinit var list: RecyclerView
    private lateinit var title: TextView
    private lateinit var hint: TextView
    private val adapter = EntryAdapter()
    private lateinit var touch: ItemTouchHelper
    /** Élément déplacé à la télécommande (-1 = aucun). */
    private var moving = -1

    private val pickFiles = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNullOrEmpty()) return@registerForActivityResult
        val added = uris.map { uri ->
            keep(uri)
            val file = displayName(uri) ?: uri.lastPathSegment.orEmpty()
            Channel(MadePlaylists.title(file), uri.toString(), group = getString(R.string.ed_files))
        }
        addAll(added)
    }

    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        tree ?: return@registerForActivityResult
        keep(tree)
        lifecycleScope.launch {
            val found = withContext(Dispatchers.IO) { runCatching { folderMedia(tree) }.getOrDefault(emptyList()) }
            if (found.isEmpty()) Toast.makeText(this@PlaylistEditorActivity, R.string.ed_folder_empty, Toast.LENGTH_LONG).show()
            else addAll(found)
        }
    }

    private val openM3u = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@registerForActivityResult
        val text = runCatching { contentResolver.openInputStream(uri)?.use { Archive.text(it.readBytes()) } }.getOrNull()
        val got = Playlists.noAdult(M3uParser.parse(text.orEmpty()))
        if (got.isEmpty()) { Toast.makeText(this, R.string.ed_empty, Toast.LENGTH_LONG).show(); return@registerForActivityResult }
        if (items.isEmpty()) {
            displayName(uri)?.let { renameTo(MadePlaylists.title(it), quiet = true) }
            addAll(got)
            return@registerForActivityResult
        }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.ed_replace_or_add, got.size))
            .setPositiveButton(R.string.ed_replace) { _, _ -> items.clear(); addAll(got) }
            .setNeutralButton(R.string.ed_append) { _, _ -> addAll(got) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private val saveM3u = registerForActivityResult(ActivityResultContracts.CreateDocument("audio/x-mpegurl")) { uri ->
        uri ?: return@registerForActivityResult
        try {
            contentResolver.openOutputStream(uri, "wt")?.use { it.write(MadePlaylists.toM3u(items).toByteArray()) }
            Toast.makeText(this, getString(R.string.ed_saved, displayName(uri) ?: "$name.m3u"), Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, e.message ?: e.javaClass.simpleName, Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_editor)
        val tv = isTv(this)
        val safeH = if (tv) resources.getDimensionPixelSize(R.dimen.safe_h) else 0
        val safeV = if (tv) resources.getDimensionPixelSize(R.dimen.safe_v) else 0
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(maxOf(bars.left, safeH), maxOf(bars.top, safeV), maxOf(bars.right, safeH), maxOf(bars.bottom, safeV))
            insets
        }
        store = MadePlaylists(filesDir)
        name = savedInstanceState?.getString(EXTRA_NAME) ?: intent.getStringExtra(EXTRA_NAME)
            ?: store.freeName(getString(R.string.ed_default_name))
        items += store.read(name)

        title = findViewById(R.id.title)
        hint = findViewById(R.id.hint)
        title.setOnClickListener { askRename() }
        list = findViewById(R.id.items)
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter
        touch = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) {
            override fun onMove(rv: RecyclerView, from: RecyclerView.ViewHolder, to: RecyclerView.ViewHolder): Boolean {
                val a = from.bindingAdapterPosition; val b = to.bindingAdapterPosition
                if (!MadePlaylists.move(items, a, b)) return false
                adapter.notifyItemMoved(a, b)
                return true
            }
            override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) {}
            override fun clearView(rv: RecyclerView, vh: RecyclerView.ViewHolder) {
                super.clearView(rv, vh)
                save()
                list.post { adapter.notifyDataSetChanged() } // numéros à jour
            }
        })
        touch.attachToRecyclerView(list)

        val bar = findViewById<LinearLayout>(R.id.buttons)
        fun button(label: Int, action: () -> Unit) = bar.addView(MaterialButton(this).apply {
            setText(label)
            isAllCaps = false
            setOnClickListener { action() }
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginEnd = (6 * resources.displayMetrics.density).toInt() }
        })
        button(R.string.ed_add_file) { launchPicker { pickFiles.launch(arrayOf("video/*", "audio/*")) } }
        button(R.string.ed_add_folder) { launchPicker { pickFolder.launch(null) } }
        button(R.string.ed_add_url) { askUrl() }
        button(R.string.ed_play) { playFrom(0) }
        button(R.string.ed_save) { export() }
        button(R.string.ed_open) { launchPicker { openM3u.launch(arrayOf("*/*")) } }
        button(R.string.ed_show) {
            if (items.isEmpty()) { Toast.makeText(this, R.string.ed_empty, Toast.LENGTH_SHORT).show(); return@button }
            save()
            setResult(RESULT_OK, Intent().putExtra(RESULT_SHOW, name))
            finish()
        }
        button(R.string.ed_delete_playlist) { askDeletePlaylist() }
        refresh()
        bar.getChildAt(0)?.requestFocus()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(EXTRA_NAME, name)
    }

    private fun refresh() {
        title.text = "📝 $name  ✎"
        hint.text = if (moving >= 0) getString(R.string.ed_moving, items[moving].name)
        else if (items.isEmpty()) getString(R.string.ed_empty)
        else getString(R.string.ed_hint, items.size)
    }

    /** Enregistrement automatique dans l'appli après chaque changement. */
    private fun save() {
        store.save(name, items)
        refresh()
    }

    private fun addAll(new: List<Channel>) {
        // Contenu adulte interdit partout, y compris dans les playlists créées.
        val ok = Playlists.noAdult(new)
        if (ok.size < new.size) Toast.makeText(this, R.string.adult_banned, Toast.LENGTH_LONG).show()
        if (ok.isEmpty()) return
        val start = items.size
        items += ok
        adapter.notifyItemRangeInserted(start, ok.size)
        save()
        list.scrollToPosition(start)
        Toast.makeText(this, getString(R.string.ed_added, ok.size), Toast.LENGTH_SHORT).show()
    }

    /** Fire TV et certaines box n'ont pas de sélecteur de fichiers. */
    private fun launchPicker(go: () -> Unit) {
        try { go() } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, R.string.ed_no_picker, Toast.LENGTH_LONG).show()
        }
    }

    /** Garde l'accès au fichier / dossier choisi, pour relire la playlist plus tard. */
    private fun keep(uri: Uri) {
        try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
    }

    private fun displayName(uri: Uri): String? = try {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    } catch (_: Exception) { null }

    /** Toutes les vidéos (et sons) du dossier et de ses sous-dossiers, triées par nom comme VLC. */
    private fun folderMedia(tree: Uri): List<Channel> {
        val out = mutableListOf<Channel>()
        fun walk(docId: String, folder: String, depth: Int) {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
            val cols = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE)
            val files = mutableListOf<Triple<String, String, String?>>()
            contentResolver.query(children, cols, null, null, null)?.use { c ->
                while (c.moveToNext()) files += Triple(c.getString(0), c.getString(1) ?: "", c.getString(2))
            }
            for ((id, file, mime) in files.sortedWith(compareBy(MadePlaylists.natural) { it.second })) {
                when {
                    mime == DocumentsContract.Document.MIME_TYPE_DIR -> if (depth < 4) walk(id, file, depth + 1)
                    MadePlaylists.isMedia(file, mime) ->
                        out += Channel(MadePlaylists.title(file), DocumentsContract.buildDocumentUriUsingTree(tree, id).toString(), group = folder)
                }
                if (out.size >= 2000) return
            }
        }
        val root = DocumentsContract.getTreeDocumentId(tree)
        walk(root, root.substringAfterLast(':').substringAfterLast('/').ifBlank { getString(R.string.ed_files) }, 0)
        return out
    }

    private fun askUrl() {
        val pad = (16 * resources.displayMetrics.density).toInt()
        val url = EditText(this).apply {
            setHint(R.string.ed_url_hint)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        val label = EditText(this).apply { setHint(R.string.ed_url_name); setSingleLine() }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
            addView(url); addView(label)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.ed_add_url)
            .setView(box)
            .setPositiveButton(R.string.ok) { _, _ ->
                var u = StreamUrl.clean(url.text.toString())
                if (u.isBlank()) return@setPositiveButton
                if ("://" !in u && StreamUrl.looksLikeHost(u)) u = StreamUrl.withScheme(u)
                val n = label.text.toString().trim().ifBlank { StreamUrl.guessName(u) }
                addAll(listOf(Channel(n, u, group = getString(R.string.my_links))))
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun export() {
        if (items.isEmpty()) { Toast.makeText(this, R.string.ed_empty, Toast.LENGTH_SHORT).show(); return }
        val file = MadePlaylists.safe(name).replace(' ', '_') + ".m3u"
        try {
            saveM3u.launch(file)
        } catch (e: ActivityNotFoundException) {
            // Pas de sélecteur (Fire TV) : dans le dossier de l'appli sur le stockage de l'appareil.
            val dir = getExternalFilesDir(null) ?: filesDir
            val f = java.io.File(dir, file)
            f.writeText(MadePlaylists.toM3u(items))
            AlertDialog.Builder(this).setMessage(getString(R.string.ed_saved_local, f.absolutePath)).setPositiveButton(R.string.ok, null).show()
        }
    }

    private fun askRename() {
        val input = EditText(this).apply { setText(name); setSingleLine(); selectAll() }
        AlertDialog.Builder(this)
            .setTitle(R.string.ed_rename)
            .setView(input)
            .setPositiveButton(R.string.ok) { _, _ -> renameTo(input.text.toString(), quiet = false) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun renameTo(wanted: String, quiet: Boolean) {
        val new = MadePlaylists.safe(wanted)
        if (new == name) return
        store.save(name, items)
        if (!store.rename(name, new)) {
            if (!quiet) Toast.makeText(this, R.string.ed_name_taken, Toast.LENGTH_SHORT).show()
            return
        }
        val prefs = Prefs(this)
        if (prefs.playlistUrl == MadePlaylists.KEY + name) prefs.playlistUrl = MadePlaylists.KEY + new
        name = new
        refresh()
    }

    private fun askDeletePlaylist() {
        AlertDialog.Builder(this)
            .setMessage(getString(R.string.ed_delete_confirm, name))
            .setPositiveButton(R.string.delete_selected) { _, _ ->
                store.delete(name)
                items.clear()
                finish()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun playFrom(i: Int) {
        if (items.isEmpty()) { Toast.makeText(this, R.string.ed_empty, Toast.LENGTH_SHORT).show(); return }
        startActivity(
            Intent(this, PlayerActivity::class.java)
                .putExtra(PlayerActivity.EXTRA_URLS, ArrayList(items.map { it.url }))
                .putExtra(PlayerActivity.EXTRA_NAMES, ArrayList(items.map { it.name }))
                .putExtra(PlayerActivity.EXTRA_INDEX, i.coerceIn(0, items.size - 1))
        )
    }

    private fun itemMenu(i: Int) {
        val c = items.getOrNull(i) ?: return
        val labels = arrayOf(R.string.ed_play_from, R.string.ed_move, R.string.ed_up, R.string.ed_down, R.string.ed_rename_item, R.string.ed_remove).map { getString(it) }
        AlertDialog.Builder(this)
            .setTitle(c.name)
            .setItems(labels.toTypedArray()) { _, which ->
                when (which) {
                    0 -> playFrom(i)
                    1 -> { moving = i; adapter.notifyItemRangeChanged(0, items.size); refresh() }
                    2 -> step(i, -1)
                    3 -> step(i, 1)
                    4 -> renameItem(i)
                    else -> { items.removeAt(i); adapter.notifyItemRemoved(i); adapter.notifyItemRangeChanged(i, items.size - i); save() }
                }
            }
            .show()
    }

    private fun renameItem(i: Int) {
        val input = EditText(this).apply { setText(items[i].name); setSingleLine(); selectAll() }
        AlertDialog.Builder(this)
            .setTitle(R.string.ed_rename_item)
            .setView(input)
            .setPositiveButton(R.string.ok) { _, _ ->
                val n = input.text.toString().trim()
                if (n.isEmpty()) return@setPositiveButton
                if (Playlists.isAdultText(n)) { Toast.makeText(this, R.string.adult_banned, Toast.LENGTH_LONG).show(); return@setPositiveButton }
                items[i] = items[i].copy(name = n)
                adapter.notifyItemChanged(i)
                save()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** Monte (-1) ou descend (+1) l'élément d'une place ; le focus le suit. */
    private fun step(i: Int, delta: Int): Int {
        val to = i + delta
        if (!MadePlaylists.move(items, i, to)) return i
        adapter.notifyItemMoved(i, to)
        adapter.notifyItemChanged(i); adapter.notifyItemChanged(to)
        save()
        list.scrollToPosition(to)
        list.post { list.findViewHolderForAdapterPosition(to)?.itemView?.requestFocus() }
        return to
    }

    /** Télécommande : en mode « Déplacer », ▲ ▼ bougent l'élément, OK ou Retour le pose. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (moving >= 0) {
            if (event.action == KeyEvent.ACTION_DOWN) when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> { moving = step(moving, -1); refresh(); return true }
                KeyEvent.KEYCODE_DPAD_DOWN -> { moving = step(moving, 1); refresh(); return true }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BACK -> {
                    val was = moving
                    moving = -1
                    adapter.notifyItemRangeChanged(0, items.size)
                    list.post { list.findViewHolderForAdapterPosition(was)?.itemView?.requestFocus() }
                    refresh()
                    return true
                }
            }
            if (event.action == KeyEvent.ACTION_UP && event.keyCode in setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN)) return true
        }
        return super.dispatchKeyEvent(event)
    }

    private inner class EntryAdapter : RecyclerView.Adapter<EntryAdapter.Holder>() {
        inner class Holder(v: View) : RecyclerView.ViewHolder(v) {
            val handle: TextView = v.findViewById(R.id.handle)
            val number: TextView = v.findViewById(R.id.number)
            val name: TextView = v.findViewById(R.id.name)
            val detail: TextView = v.findViewById(R.id.detail)
        }

        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val h = Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_entry, parent, false))
            h.itemView.setOnClickListener { h.bindingAdapterPosition.takeIf { it >= 0 }?.let { itemMenu(it) } }
            // Tenir la poignée ≡ (ou appui long sur la ligne) : glisser-déposer.
            h.handle.setOnTouchListener { _, e ->
                if (e.actionMasked == MotionEvent.ACTION_DOWN) touch.startDrag(h)
                false
            }
            h.itemView.setOnLongClickListener { v ->
                val p = h.bindingAdapterPosition
                if (v.isInTouchMode) touch.startDrag(h)
                else if (p >= 0) { moving = p; notifyItemRangeChanged(0, items.size); refresh() } // télécommande : mode Déplacer
                true
            }
            return h
        }

        override fun onBindViewHolder(h: Holder, position: Int) {
            val c = items[position]
            h.number.text = (position + 1).toString()
            h.name.text = c.name
            h.detail.text = if (c.url.startsWith("content://")) "📁 " + c.group else c.url.substringBefore('|')
            h.handle.text = if (position == moving) "↕" else "≡"
            h.itemView.alpha = if (moving >= 0 && position != moving) 0.6f else 1f
        }
    }
}
