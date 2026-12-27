package com.androidharness.app.access

/**
 * The apps app control must never read. A screen read is sent to the model, and his model can be a
 * cloud one, so a banking app, a password manager or an authenticator on screen must not become
 * text in a prompt. Matching is on the package name, which is the only thing the system tells us
 * before the screen is read.
 *
 * Two parts: exact packages for the password managers and authenticators that matter, and word
 * matches for the banking and wallet apps whose package names we cannot list exhaustively. A false
 * positive only means the agent cannot help with that app, which is the safe way to be wrong.
 */
object SensitivePackages {

    private val exact = setOf(
        // password managers
        "com.onepassword.android", "com.agilebits.onepassword", "com.lastpass.lpandroid",
        "com.bitwarden.android", "com.x8bit.bitwarden", "com.dashlane", "com.dashlane.dashlanephonefinal",
        "com.keepersecurity.passwordmanager", "com.keepassdroid", "keepass2android.keepass2android",
        "com.nordpass.android.app.password_manager", "com.samsung.android.samsungpass",
        "com.microsoft.office.msautofill", "com.google.android.gms.auth.api.credentials",
        // authenticators
        "com.google.android.apps.authenticator2", "com.microsoft.authenticator",
        "com.azure.authenticator", "com.authy.authy", "org.fedorahosted.freeotp",
        "com.duosecurity.duomobile", "com.salesforce.authenticator", "com.authenticator.auth",
        "com.ivyit.android.authenticator", "me.jmh.authenticatorpro",
    )

    private val words = listOf(
        "bank", "banking", "wallet", "authenticator", "password", "passwords", "keepass",
        "1password", "bitwarden", "dashlane", "lastpass", "nordpass", "vault", "otp", "2fa",
        "cib", "nbe", "banquemisr", "qnb", "hsbc", "paypal", "venmo", "cashapp", "instapay",
        "meeza", "fawry", "valu", "telda", "mogo",
    )

    /** True when this app must not be read. [packageName] is the foreground app's package. */
    fun blocks(packageName: String?): Boolean {
        val name = packageName?.trim()?.lowercase().orEmpty()
        if (name.isEmpty()) return false
        if (name in exact) return true
        val tail = name.substringAfterLast('.').replace("_", "").replace("-", "")
        return words.any { word ->
            // Whole-word-ish matching on the package segments, so "banking" matches but
            // "mybankinglessons" style noise does not turn every app into a refusal.
            name.split('.', '_', '-').any { it == word } || tail.startsWith(word) || tail == word
        }
    }
}
