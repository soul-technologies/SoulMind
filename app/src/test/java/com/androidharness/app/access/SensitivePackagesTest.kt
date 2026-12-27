package com.androidharness.app.access

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The line that keeps his secrets on the phone. A screen read is sent to the model, so a password
 * value must never appear in it, and a banking or password-manager app must not be read at all.
 */
class SensitivePackagesTest {

    @Test
    fun bankingAndPasswordAppsAreNeverRead() {
        listOf(
            "com.bitwarden.android",
            "com.onepassword.android",
            "com.google.android.apps.authenticator2",
            "com.microsoft.authenticator",
            "com.bank.misr.mobile",
            "com.cib.mobilebanking",
            "com.qnb.mobile",
            "com.paypal.android.p2pmobile",
            "com.google.android.apps.walletnfcrel",
            "com.instapay.app",
        ).forEach { pkg -> assertTrue("$pkg must be refused", SensitivePackages.blocks(pkg)) }
    }

    @Test
    fun ordinaryAppsAreReadable() {
        listOf(
            "com.android.settings",
            "com.android.settings.intelligence",
            "com.whatsapp",
            "com.google.android.youtube",
            "com.android.chrome",
            "com.soultechnologies.soulmind.debug",
        ).forEach { pkg -> assertFalse("$pkg must be readable", SensitivePackages.blocks(pkg)) }
    }

    @Test
    fun nothingIsBlockedWithoutAPackage() {
        assertFalse(SensitivePackages.blocks(null))
        assertFalse(SensitivePackages.blocks(""))
    }

    @Test
    fun aPasswordFieldNeverShowsItsValue() {
        assertEquals(
            ScreenText.PASSWORD_MASK,
            ScreenText.labelFor(text = "hunter2", description = null, hint = null, isPassword = true),
        )
        assertEquals(
            ScreenText.PASSWORD_MASK,
            ScreenText.labelFor(text = null, description = "PIN 1234", hint = null, isPassword = true),
        )
    }

    @Test
    fun ordinaryFieldsShowTheirWords() {
        assertEquals(
            "Search settings",
            ScreenText.labelFor(text = "Search settings", description = null, hint = null, isPassword = false),
        )
        assertEquals(
            "Search",
            ScreenText.labelFor(text = " ", description = "Search", hint = null, isPassword = false),
        )
        assertEquals(
            "Search",
            ScreenText.labelFor(text = null, description = null, hint = "Search", isPassword = false),
        )
        assertEquals(
            "",
            ScreenText.labelFor(text = null, description = null, hint = null, isPassword = false),
        )
    }
}
