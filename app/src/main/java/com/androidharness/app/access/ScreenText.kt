package com.androidharness.app.access

/**
 * The words a screen row shows. Kept out of the service so the rule that matters can be tested
 * without a phone: a password field never shows its value, because whatever is read goes to the
 * model, and his model can be a cloud one.
 */
object ScreenText {

    /** What a password field reads as, so the value never leaves the phone. */
    const val PASSWORD_MASK = "••••••"

    fun labelFor(text: String?, description: String?, hint: String?, isPassword: Boolean): String {
        if (isPassword) return PASSWORD_MASK
        val t = text?.trim().orEmpty()
        val d = description?.trim().orEmpty()
        val h = hint?.trim().orEmpty()
        return when {
            t.isNotEmpty() -> t
            d.isNotEmpty() -> d
            h.isNotEmpty() -> h
            else -> ""
        }
    }
}
