package az.pdr.earning

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase96Test {

    @Test
    fun parseAndFormatHexColors() {
        val parsed = AppColorPalette.parseHexColor("#2c6e69")
        assertNotNull(parsed)
        assertEquals("#2C6E69", AppColorPalette.formatHexColor(parsed!!))
        assertEquals("#FF5A5F", AppColorPalette.formatHexColor(AppColorPalette.parseHexColor("ff5a5f")!!))
        assertNull(AppColorPalette.parseHexColor("#12345"))
        assertNull(AppColorPalette.parseHexColor("not-a-color"))
        assertNull(AppColorPalette.parseHexColor(""))
    }

    @Test
    fun nearestIconMatchesExactAndCustomColors() {
        AppColorPalette.ICON_HEXES.forEachIndexed { idx, hex ->
            val argb = AppColorPalette.parseHexColor(hex)!!
            assertEquals("Exact icon match failed for $hex", idx, AppColorPalette.nearestIconIndex(argb))
        }
        // Bright cyan near #29A9E8 (index 9)
        assertEquals(9, AppColorPalette.nearestIconIndex(AppColorPalette.parseHexColor("#25A4E5")!!))
        // Deep red near #FF5A5F (index 8)
        assertEquals(8, AppColorPalette.nearestIconIndex(AppColorPalette.parseHexColor("#E84A4F")!!))
    }

    @Test
    fun resolveIconIndexRespectsFollowToggleAndModes() {
        assertEquals(0, AppColorPalette.resolveIconIndex(AccentMode.PALETTE, "#3D6A8F", followColor = false))
        assertEquals(0, AppColorPalette.resolveIconIndex(AccentMode.WARM_PAPER, "#3D6A8F", followColor = true))
        assertEquals(0, AppColorPalette.resolveIconIndex(AccentMode.DYNAMIC, "#3D6A8F", followColor = true))
        assertEquals(1, AppColorPalette.resolveIconIndex(AccentMode.PALETTE, "#3D6A8F", followColor = true))
        assertEquals(11, AppColorPalette.resolveIconIndex(AccentMode.PALETTE, "#5C6BC0", followColor = true))
        assertEquals(9, AppColorPalette.resolveIconIndex(AccentMode.CUSTOM, "#27A8EB", followColor = true))
    }

    @Test
    fun contrastRatioAndBestOnColorReadableForAllPaletteSwatches() {
        AppColorPalette.APP_HEXES.forEach { hex ->
            val bg = AppColorPalette.parseHexColor(hex)!!
            val on = AppColorPalette.bestOnColor(bg)
            val ratio = AppColorPalette.contrastRatio(on, bg)
            assertTrue("Expected >= 4.5 contrast for $hex, got $ratio", ratio >= 4.5)
        }
        val lightCard = 0xFFFFFFFF.toInt()
        val yellow = AppColorPalette.parseHexColor("#FFE600")!!
        val adjusted = AppColorPalette.ensureReadableAccent(yellow, lightCard, dark = false)
        assertTrue(AppColorPalette.contrastRatio(adjusted, lightCard) >= 4.5)

        val darkCard = 0xFF1C1C19.toInt()
        val deepBlue = AppColorPalette.parseHexColor("#0A1A3A")!!
        val adjustedDark = AppColorPalette.ensureReadableAccent(deepBlue, darkCard, dark = true)
        assertTrue(AppColorPalette.contrastRatio(adjustedDark, darkCard) >= 4.5)
    }

    @Test
    fun fontScaleAndSuggestionLimitClampProperly() {
        assertEquals(85, FontScaleUtils.clamp(50))
        assertEquals(100, FontScaleUtils.clamp(100))
        assertEquals(140, FontScaleUtils.clamp(220))
        assertEquals(1.15f, FontScaleUtils.toMultiplier(115), 0.001f)

        assertEquals(3, SuggestionLimitUtils.clamp(1))
        assertEquals(8, SuggestionLimitUtils.clamp(8))
        assertEquals(12, SuggestionLimitUtils.clamp(30))
    }

    @Test
    fun legacyAppearanceImportParsesOldBackupAndClamps() {
        val oldJson = JSONObject().apply {
            put("color", "#3d6a8f")
            put("sys", false)
            put("fsv", 175) // should clamp to 140
            put("search", false)
            put("trashAuto", false)
            put(
                "prefs",
                JSONObject().apply {
                    put("mo", 1)
                    put("hp", false)
                    put("sw", false)
                    put("ic", JSONObject().apply { put("follow", false) })
                }
            )
        }.toString()

        val patch = LegacyAppearanceImport.parseFromBackupJson(oldJson)
        assertTrue(patch.hasAnySetting)
        assertEquals(AccentMode.PALETTE, patch.accentMode)
        assertEquals("#3D6A8F", patch.accentHex)
        assertEquals(140, patch.fontScalePct)
        assertEquals(MotionLevel.SUBTLE, patch.motionLevel)
        assertEquals(false, patch.hapticsEnabled)
        assertEquals(false, patch.swipeTabs)
        assertEquals(false, patch.searchEnabled)
        assertEquals(false, patch.trashAutoClean)
        assertEquals(false, patch.iconFollowsColor)

        val applied = patch.applyTo(SettingsData())
        assertEquals("palette", applied.accentMode)
        assertEquals("#3D6A8F", applied.accentColorHex)
        assertEquals(140, applied.fontScalePct)
        assertEquals(1, applied.motionLevel)
        assertFalse(applied.hapticsEnabled)
        assertFalse(applied.featureSwipeTabs)
        assertFalse(applied.featureSearch)
        assertFalse(applied.trashAutoClean)
        assertFalse(applied.iconFollowsColor)
    }

    @Test
    fun legacyAppearanceImportHandlesDynamicCustomAndNewBackups() {
        val dynJson = """{"sys":true,"color":"#ff0000","fsv":70}"""
        val dynPatch = LegacyAppearanceImport.parseFromBackupJson(dynJson)
        assertTrue(dynPatch.hasAnySetting)
        assertEquals(AccentMode.DYNAMIC, dynPatch.accentMode)
        assertEquals(85, dynPatch.fontScalePct)

        val customJson = """{"color":"#123456","prefs":{"mo":0}}"""
        val customPatch = LegacyAppearanceImport.parseFromBackupJson(customJson)
        assertEquals(AccentMode.CUSTOM, customPatch.accentMode)
        assertEquals("#123456", customPatch.accentHex)
        assertEquals(MotionLevel.OFF, customPatch.motionLevel)

        // New backup with appSettings should be skipped by legacy importer
        val newJson = SettingsData(accentMode = "palette", accentColorHex = "#A14D63").applyToHeader("{}")
        val newPatch = LegacyAppearanceImport.parseFromBackupJson(newJson)
        assertFalse(newPatch.hasAnySetting)
    }

    @Test
    fun settingsDataRoundTripsAllPhase96Fields() {
        val original = SettingsData(
            currency = "EUR",
            defaultRate = 18,
            accentMode = AccentMode.CUSTOM.key,
            accentColorHex = "#1A7F64",
            fontScalePct = 125,
            motionLevel = MotionLevel.SUBTLE.code,
            hapticsEnabled = false,
            iconFollowsColor = false,
            featureItems = false,
            featureRemote = false,
            featureCredit = true,
            featureBreak = false,
            featureSearch = false,
            featureSwipeTabs = false,
            itemsSearchEnabled = false,
            itemsSuggestionsEnabled = false,
            itemsSuggestionsLimit = 5,
            itemsLastPriceHint = false
        )
        val header = original.applyToHeader("{}")
        val restored = SettingsData.fromHeader(header)
        assertEquals(original, restored)
    }

    @Test
    fun migration2To3CoversAllNewSettingsColumns() {
        assertEquals(16, MigrationSql.ALTER_SETTINGS_V2_TO_V3.size)
        assertTrue(MigrationSql.ALTER_SETTINGS_V2_TO_V3.all { it.startsWith("ALTER TABLE `settings` ADD COLUMN ") })
    }
}
