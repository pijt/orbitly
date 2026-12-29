package app.orbitly

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Zugriff auf normale Dateien: Android 10 über die Speicherrechte, ab Android 11 über das Sonderrecht. */
class FileAccessR18Test {
    private fun allowed(sdk: Int, manager: Boolean = false, read: Boolean = false, write: Boolean = false) =
        FileSettingsLogic.filesAllowed(sdk = sdk, manager = manager, read = read, write = write)

    @Test fun android10BrauchtBeideSpeicherrechte() {
        assertFalse(allowed(29))
        assertFalse(allowed(29, read = true))
        assertTrue(allowed(29, read = true, write = true))
    }

    @Test fun abAndroid11ZaehltNurDasSonderrecht() {
        assertFalse(allowed(30, read = true, write = true))
        assertTrue(allowed(34, manager = true))
    }

    @Test fun appInfoNurWennAndroidNichtMehrFragt() {
        fun info(granted: Boolean, before: Boolean, after: Boolean) =
            FileSettingsLogic.needsAppInfo(granted = granted, rationaleBefore = before, rationaleAfter = after)
        assertTrue(info(granted = false, before = false, after = false))
        assertFalse(info(granted = false, before = false, after = true)) // erste Ablehnung
        assertFalse(info(granted = false, before = true, after = false)) // gerade „Nicht mehr fragen“ gewählt
        assertFalse(info(granted = true, before = false, after = false))
    }
}
