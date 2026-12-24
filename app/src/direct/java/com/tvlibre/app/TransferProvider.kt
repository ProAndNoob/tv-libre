package com.tvlibre.app

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.ParcelFileDescriptor
import java.io.File

/**
 * Donne à M'toussa TV (même auteur, même clé de signature) tout ce que j'ai ajouté dans
 * TV Libre. Aucune autre appli ne peut le lire. TV Libre n'a pas besoin d'être ouverte.
 */
class TransferProvider : ContentProvider() {
    override fun onCreate() = true

    private fun allowed(): Boolean {
        val ctx = context ?: return false
        val pm = ctx.packageManager
        val callers = pm.getPackagesForUid(Binder.getCallingUid()).orEmpty()
        return Transfer.PRO_PACKAGE in callers && pm.checkSignatures(ctx.packageName, Transfer.PRO_PACKAGE) == PackageManager.SIGNATURE_MATCH
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        if (!allowed()) throw SecurityException("Réservé à SABEG TV Pro")
        val ctx = context!!
        val id = Binder.clearCallingIdentity()
        try {
            val text = Transfer.encode(Transfer.collect(Prefs(ctx), MadePlaylists(ctx.filesDir), ctx.filesDir))
            val f = File(File(ctx.cacheDir, "transfert").apply { mkdirs() }, "tout.json")
            f.writeText(text)
            return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
        } finally {
            Binder.restoreCallingIdentity(id)
        }
    }

    override fun getType(uri: Uri) = "application/json"
    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
}
