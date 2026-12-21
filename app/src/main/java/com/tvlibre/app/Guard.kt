package com.tvlibre.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast

/**
 * Filet de sécurité : une erreur dans un travail d'arrière-plan (serveur mort, réponse énorme
 * ou illisible…) ne ferme plus l'appli. Elle est notée (journal « TVLibreGarde » et
 * files/erreurs.txt) et un petit message s'affiche ; l'écran reste ouvert.
 * Une vraie panne de l'écran lui-même garde le comportement normal d'Android.
 */
object Guard {
    const val TAG = "TVLibreGarde"

    fun install(ctx: Context) {
        val app = ctx.applicationContext
        val system = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            if (survivable(t)) {
                note(app, t, e)
            } else {
                // Vraie fermeture : la cause est gardée pour Réglages > Journal des erreurs.
                runCatching { write(app, "FERMETURE [${t.name}]", e) }
                system?.uncaughtException(t, e)
            }
        }
    }

    /**
     * Fil d'arrière-plan : il peut s'arrêter sans fermer l'appli. Fil principal : seulement si
     * l'erreur vient d'une tâche (coroutine) terminée, et non de l'affichage lui-même.
     */
    private fun survivable(t: Thread): Boolean {
        if (t !== Looper.getMainLooper().thread) return true
        return Thread.currentThread().stackTrace.any {
            it.className.startsWith("kotlinx.coroutines.CoroutineExceptionHandlerKt") ||
                it.methodName == "handleCoroutineException" || it.methodName == "handleJobException"
        }
    }

    private fun file(ctx: Context) = java.io.File(ctx.applicationContext.filesDir, "erreurs.txt")

    private fun write(ctx: Context, where: String, e: Throwable) {
        val f = file(ctx)
        if (f.length() > 200_000) f.delete()
        f.appendText("${java.util.Date()} $where ${Log.getStackTraceString(e).take(3000)}\n\n")
    }

    /** Erreur rattrapée ailleurs (lecture, rangement…) : notée dans le journal. */
    fun record(ctx: Context, where: String, e: Throwable) {
        Log.e(TAG, "Erreur évitée ($where)", e)
        runCatching { write(ctx, "[$where]", e) }
    }

    /** Dernières erreurs notées, les plus récentes d'abord (Réglages > Journal des erreurs). */
    fun journal(ctx: Context, max: Int = 6000): String = runCatching {
        file(ctx).readText().split("\n\n").filter { it.isNotBlank() }.reversed().joinToString("\n\n").take(max)
    }.getOrDefault("")

    fun clear(ctx: Context) { runCatching { file(ctx).delete() } }

    private fun note(app: Context, t: Thread, e: Throwable) {
        Log.e(TAG, "Erreur évitée (fil ${t.name})", e)
        if (e is OutOfMemoryError) System.gc()
        runCatching { write(app, "[${t.name}]", e) }
        runCatching {
            Handler(Looper.getMainLooper()).post {
                runCatching { Toast.makeText(app, "⚠ " + Loader.problem(e), Toast.LENGTH_LONG).show() }
            }
        }
    }
}
