package io.github.mcmahobt.golfswing.pose

import android.content.Context

/** Keeps the user's height, weight and sex in the app's private settings. Never uploaded or committed. */
object BodyProfileStore {
    private const val FILE = "body"

    fun load(context: Context): BodyProfile? {
        val p = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val h = p.getFloat("heightM", 0f)
        if (h <= 0f) return null
        return BodyProfile(h, p.getFloat("weightKg", 75f), p.getBoolean("female", false))
    }

    fun save(context: Context, b: BodyProfile) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putFloat("heightM", b.heightM).putFloat("weightKg", b.weightKg).putBoolean("female", b.female)
            .apply()
    }
}
