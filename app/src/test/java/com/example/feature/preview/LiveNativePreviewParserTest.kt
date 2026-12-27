package com.example.feature.preview

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveNativePreviewParserTest {

    @Test
    fun parseFiles_extractsAppNameColorsScreensElementsAndNavTabs() {
        val files = mapOf(
            "app/src/main/res/values/strings.xml" to """
                <resources>
                    <string name="app_name">Pulse Notes</string>
                </resources>
            """.trimIndent(),
            "app/src/main/java/com/demo/notes/ui/theme/Theme.kt" to """
                package com.demo.notes.ui.theme
                import androidx.compose.material3.darkColorScheme
                import androidx.compose.ui.graphics.Color
                val BrandTeal = Color(0xFF00BFA5)
                val BrandViolet = Color(0xFF7C4DFF)
                private val AppDarkScheme = darkColorScheme(
                    primary = BrandTeal,
                    secondary = BrandViolet
                )
            """.trimIndent(),
            "app/src/main/java/com/demo/notes/ui/HomeScreen.kt" to """
                package com.demo.notes.ui
                import androidx.compose.material3.*
                import androidx.compose.runtime.*
                @Composable
                fun HomeScreen() {
                    Scaffold(
                        topBar = { TopAppBar(title = { Text("My Notes") }) },
                        floatingActionButton = {
                            ExtendedFloatingActionButton(onClick = {}) { Text("New Note") }
                        },
                        bottomBar = {
                            NavigationBar {
                                NavigationBarItem(selected = true, onClick = {}, icon = {}, label = { Text("Home") })
                                NavigationBarItem(selected = false, onClick = {}, icon = {}, label = { Text("Settings") })
                            }
                        }
                    ) {
                        OutlinedTextField(value = "", onValueChange = {}, label = { Text("Search notes") })
                        FilterChip(selected = false, onClick = {}, label = { Text("Pinned") })
                        Button(onClick = {}) { Text("Save Note") }
                        Card(onClick = {}) { Text("Weekly Sprint Plan") }
                    }
                }
            """.trimIndent(),
            "app/src/main/java/com/demo/notes/ui/SettingsScreen.kt" to """
                package com.demo.notes.ui
                import androidx.compose.material3.*
                import androidx.compose.runtime.*
                @Composable
                fun SettingsScreen() {
                    Text("Dark Mode")
                    Switch(checked = true, onCheckedChange = {})
                    OutlinedButton(onClick = {}) { Text("Export Backup") }
                }
            """.trimIndent()
        )

        val model = LiveNativePreviewParser.parseFiles(
            projectId = "proj_pulse",
            files = files,
            fallbackProjectName = "Fallback"
        )

        assertEquals("Pulse Notes", model.appName)
        assertEquals("com.demo.notes.ui.theme", model.packageName)
        assertEquals(Color(0xFF00BFA5), model.primaryColor)
        assertEquals(Color(0xFF7C4DFF), model.secondaryColor)
        assertTrue(model.prefersDark)
        assertEquals(2, model.screens.size)
        assertEquals(2, model.navTabs.size)
        assertEquals("HomeScreen", model.navTabs[0].targetScreenName)
        assertEquals("SettingsScreen", model.navTabs[1].targetScreenName)

        val home = model.screens.firstOrNull { it.name == "HomeScreen" }
        assertNotNull(home)
        assertEquals("My Notes", home!!.title)
        assertTrue(home.hasFab)
        assertTrue(home.hasSearchField)
        assertTrue(home.elements.any { it.kind == LivePreviewElementKind.TEXT_FIELD && it.label == "Search notes" })
        assertTrue(home.elements.any { it.kind == LivePreviewElementKind.BUTTON && it.label == "Save Note" })
        assertTrue(home.elements.any { it.kind == LivePreviewElementKind.CHIP && it.label == "Pinned" })
        assertTrue(home.elements.any { it.kind == LivePreviewElementKind.CARD_ITEM && it.label == "Weekly Sprint Plan" })

        val settings = model.screens.firstOrNull { it.name == "SettingsScreen" }
        assertNotNull(settings)
        assertTrue(settings!!.elements.any { it.kind == LivePreviewElementKind.SWITCH_ITEM })
        assertTrue(settings.elements.any { it.kind == LivePreviewElementKind.OUTLINED_BUTTON && it.label == "Export Backup" })
    }
}
