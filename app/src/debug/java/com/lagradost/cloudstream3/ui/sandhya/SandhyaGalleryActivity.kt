package com.lagradost.cloudstream3.ui.sandhya

import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.lagradost.cloudstream3.ui.music.SynkaAmbientBackground
import com.lagradost.cloudstream3.ui.music.SynkaPalette

/**
 * Debug-only design gallery for the Sandhya look (Phase 0). It lives in the debug source set,
 * so it never ships in a release build. It shows the colours with their computed contrast,
 * the type scale, the three glass strengths over bright artwork, the tab bar shape, the
 * artwork tint and a spring.
 */
class SandhyaGalleryActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
        )
        setContent { SandhyaGallery() }
    }
}

@Composable
private fun SandhyaGallery() {
    val context = LocalContext.current
    var setting by remember { mutableStateOf(SandhyaFlags.glassSetting(context)) }
    var newUi by remember { mutableStateOf(SandhyaFlags.isNewUiEnabled(context)) }
    SandhyaTheme(glassSetting = setting) {
        val c = Sandhya.colors
        val tier = LocalGlassTier.current
        Box(Modifier.fillMaxSize().background(c.canvas)) {
            SynkaAmbientBackground(Modifier.fillMaxSize())
            LazyColumn(
                modifier = Modifier.fillMaxSize().systemBarsPadding(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Synka", color = c.text, style = SandhyaType.display)
                        Text("\u092e\u094b\u0930 \u00b7 Mor", color = c.accent, style = SandhyaType.title)
                        Text(
                            "Phase 0 design gallery. Debug builds only.",
                            color = c.textQuiet,
                            style = SandhyaType.caption,
                        )
                    }
                }
                item { SandboxLogSection() }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SectionTitle("New Synka UI")
                        Chip(if (newUi) "New UI: ON" else "New UI: OFF", selected = newUi) {
                            newUi = !newUi
                            SandhyaFlags.setNewUiEnabled(context, newUi)
                        }
                        Text(
                            "Restart Synka after changing this. On: the bottom bar floats in the Sandhya look. Off: the app is exactly as before.",
                            color = c.textQuiet,
                            style = SandhyaType.caption,
                        )
                    }
                }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SectionTitle("Glass")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            GlassSetting.values().forEach { option ->
                                Chip(option.name, selected = option == setting) {
                                    setting = option
                                    SandhyaFlags.setGlassSetting(context, option)
                                }
                            }
                        }
                        Text(
                            "Android ${Build.VERSION.SDK_INT}, tier ${tier.name}. " +
                                "Backdrop blur wired: ${if (SandhyaGlass.BACKDROP_BLUR_WIRED) "yes" else "no (Phase 1)"}. " +
                                "Panels are tint only, the harder case for reading. Blur will only help.",
                            color = c.textQuiet,
                            style = SandhyaType.caption,
                        )
                        ArtworkWithPanels()
                    }
                }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SectionTitle("Colour and contrast on the canvas")
                        SwatchRow("Chandan, text", SynkaPalette.Chandan)
                        SwatchRow("Soft silver, quiet text", SynkaPalette.SoftSilver)
                        SwatchRow("Mor (peacock teal), accent", SynkaPalette.Mor)
                        SwatchRow("Mor light, current track", SynkaPalette.MorLight)
                        val whiteOnCrimson = contrastRatio(SynkaPalette.Chandan, SynkaPalette.Danger)
                        SwatchRow(
                            "Danger, delete only (text on it: ${"%.1f".format(whiteOnCrimson)}:1, icons only)",
                            SynkaPalette.Danger,
                        )
                        Box(
                            Modifier
                                .clip(SandhyaShapes.pill)
                                .sandhyaAccentFill()
                                .padding(horizontal = 28.dp, vertical = 14.dp),
                        ) {
                            Text("Play", color = c.canvas, style = SandhyaType.bodyStrong)
                        }
                    }
                }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionTitle("Type")
                        Text("Continue Watching", color = c.text, style = SandhyaType.display)
                        Text(
                            "\u0906\u092a\u0915\u0940 \u092b\u093c\u093f\u0932\u094d\u092e\u0947\u0902, \u0906\u092a\u0915\u093e \u0938\u0902\u0917\u0940\u0924",
                            color = c.text,
                            style = SandhyaType.display,
                        )
                        Text("Title, 20 sp semibold", color = c.text, style = SandhyaType.title)
                        Text("Body, 15 sp. The quick brown fox jumps over the lazy dog.", color = c.text, style = SandhyaType.body)
                        Text("Caption, 12 sp, quiet", color = c.textQuiet, style = SandhyaType.caption)
                        Text("01:23:45  \u00b7  S2 E4  \u00b7  1111", color = c.text, style = SandhyaType.numeric)
                    }
                }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SectionTitle("Shapes and the tab bar")
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Box(
                                Modifier
                                    .width(80.dp)
                                    .aspectRatio(SandhyaShapes.POSTER_RATIO)
                                    .clip(SandhyaShapes.poster)
                                    .background(Brush.verticalGradient(listOf(Color(0xFF2A5560), Color(0xFFC9875A)))),
                            )
                            Box(
                                Modifier
                                    .weight(1f)
                                    .height(120.dp)
                                    .clip(SandhyaShapes.card)
                                    .background(c.ink),
                            ) {
                                Text("Card, 20 dp", color = c.textQuiet, style = SandhyaType.caption, modifier = Modifier.padding(12.dp))
                            }
                        }
                        TabBarMock()
                    }
                }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SectionTitle("Artwork tint (at most 25%, text keeps 4.5:1)")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(
                                Color(0xFFE63946),
                                Color(0xFFFFD983),
                                Color(0xFF3FA7FF),
                                Color(0xFFFFFFFF),
                            ).forEach { artwork ->
                                val tint = artworkTint(artwork)
                                Column(
                                    Modifier
                                        .weight(1f)
                                        .clip(SandhyaShapes.card)
                                        .background(tint.color)
                                        .padding(10.dp),
                                ) {
                                    Box(Modifier.size(14.dp).clip(RoundedCornerShape(4.dp)).background(artwork))
                                    Text("mix ${(tint.mix * 100).toInt()}%", color = c.text, style = SandhyaType.caption)
                                    Text("${"%.1f".format(tint.contrast)}:1", color = c.text, style = SandhyaType.caption)
                                }
                            }
                        }
                    }
                }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SectionTitle("Motion: a soft spring (tap)")
                        var on by remember { mutableStateOf(false) }
                        val progress by animateFloatAsState(
                            targetValue = if (on) 1f else 0f,
                            animationSpec = SandhyaMotion.soft(),
                            label = "gallery-spring",
                        )
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .clip(SandhyaShapes.pill)
                                .background(c.ink)
                                .clickable { on = !on },
                        ) {
                            Box(
                                Modifier
                                    .offset(x = (progress * 220f).dp + 6.dp, y = 6.dp)
                                    .size(36.dp)
                                    .clip(SandhyaShapes.pill)
                                    .sandhyaAccentFill(),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, color = Sandhya.colors.accent, style = SandhyaType.bodyStrong)
}

@Composable
private fun Chip(text: String, selected: Boolean, onClick: () -> Unit) {
    val c = Sandhya.colors
    Box(
        Modifier
            .clip(SandhyaShapes.pill)
            .background(if (selected) c.accent else c.ink)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(text, color = if (selected) c.canvas else c.text, style = SandhyaType.bodyStrong)
    }
}

@Composable
private fun SwatchRow(name: String, color: Color) {
    val c = Sandhya.colors
    val ratio = contrastRatio(color, c.canvas)
    val verdict = when {
        ratio >= 7f -> "AAA"
        ratio >= 4.5f -> "AA"
        ratio >= 3f -> "large only"
        else -> "fail"
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).background(color))
        Text(name, color = c.text, style = SandhyaType.caption, modifier = Modifier.weight(1f))
        Text("${"%.1f".format(ratio)}:1 $verdict", color = c.textQuiet, style = SandhyaType.numeric)
    }
}

/** Bright, busy "artwork" with the three glass strengths laid over it. */
@Composable
private fun ArtworkWithPanels() {
    Box(
        Modifier
            .fillMaxWidth()
            .clip(SandhyaShapes.card)
            .background(
                Brush.linearGradient(
                    listOf(Color(0xFFFFE08A), Color(0xFFFF8FB1), Color(0xFF9AD0FF), Color(0xFFFFFFFF)),
                ),
            ),
    ) {
        Canvas(Modifier.matchParentSize()) {
            for (i in 0 until 8) {
                drawRect(
                    color = Color.White.copy(alpha = 0.55f),
                    topLeft = Offset(size.width * i / 8f, 0f),
                    size = Size(size.width / 16f, size.height),
                )
            }
        }
        Column(
            Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GlassSample("Clear", GlassStrength.Clear)
            GlassSample("Frosted", GlassStrength.Frosted)
            GlassSample("Solid", GlassStrength.Solid)
        }
    }
}

@Composable
private fun GlassSample(label: String, requested: GlassStrength) {
    val c = Sandhya.colors
    val spec = rememberGlass(requested)
    Column(
        Modifier
            .fillMaxWidth()
            .sandhyaSurface(SandhyaShapes.card, spec)
            .padding(14.dp),
    ) {
        Text("$label, drawn as ${spec.strength.name}", color = c.text, style = SandhyaType.bodyStrong)
        Text("Continue Watching \u00b7 S2 E4, 18 min left", color = c.text, style = SandhyaType.body)
        Text("41 min \u00b7 1080p", color = c.textQuiet, style = SandhyaType.caption)
    }
}

@Composable
private fun TabBarMock() {
    val c = Sandhya.colors
    val spec = rememberGlass(GlassStrength.Frosted)
    var selected by remember { mutableIntStateOf(0) }
    val tabs = listOf("Home", "Search", "Files", "Music", "Settings")
    Box(
        Modifier
            .fillMaxWidth()
            .clip(SandhyaShapes.card)
            .background(
                Brush.verticalGradient(listOf(Color(0xFFFF8FB1), Color(0xFFFFD983))),
            )
            .padding(SandhyaSpacing.tabBarInset),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 64.dp)
                .sandhyaSurface(SandhyaShapes.tabBar, spec)
                .padding(6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tabs.forEachIndexed { index, name ->
                val isSelected = index == selected
                Box(
                    Modifier
                        .clip(SandhyaShapes.pill)
                        .background(if (isSelected) c.accent else Color.Transparent)
                        .clickable { selected = index }
                        .padding(horizontal = 11.dp, vertical = 10.dp),
                ) {
                    Text(
                        name,
                        color = if (isSelected) c.canvas else c.textQuiet,
                        style = SandhyaType.caption,
                    )
                }
            }
        }
    }
}

/** The in-app sandbox log: what the extension sandbox did, newest last, with a copy button. */
@Composable
private fun SandboxLogSection() {
    val c = Sandhya.colors
    val context = LocalContext.current
    var lines by remember { mutableStateOf(com.lagradost.cloudstream3.sandbox.SandboxDiagnostics.snapshot()) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle("Sandbox log")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Refresh", selected = false) {
                lines = com.lagradost.cloudstream3.sandbox.SandboxDiagnostics.snapshot()
            }
            Chip("Copy all", selected = true) {
                val text = com.lagradost.cloudstream3.sandbox.SandboxDiagnostics.snapshot().joinToString("\n")
                val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
                clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("Synka sandbox log", text))
                android.widget.Toast.makeText(context, "Sandbox log copied", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
        Text(
            if (lines.isEmpty()) "Nothing yet. Open Synka, load an extension, then come back and tap Refresh."
            else lines.takeLast(80).joinToString("\n"),
            color = c.textQuiet,
            style = SandhyaType.caption,
            modifier = Modifier
                .fillMaxWidth()
                .clip(SandhyaShapes.card)
                .background(c.ink)
                .padding(12.dp),
        )
    }
}
