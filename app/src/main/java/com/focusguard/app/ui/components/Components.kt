package com.focusguard.app.ui.components

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.draw.shadow
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.focusguard.app.data.apps.AppIcons
import com.focusguard.app.ui.theme.Fg
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Near-black canvas with a soft green glow at the top. */
@Composable
fun GlowBackground(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    Box(
        modifier
            .fillMaxSize()
            .background(Fg.Bg)
            .drawBehind {
                drawRect(
                    Brush.radialGradient(
                        colors = listOf(Fg.Glow, Color.Transparent),
                        center = Offset(size.width / 2f, 0f),
                        radius = size.width * 1.1f,
                    ),
                )
            },
        content = content,
    )
}

/** Page title row with an optional trailing pill. */
@Composable
fun PageHeader(title: String, trailing: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
        trailing?.invoke()
    }
}

@Composable
fun SectionHeader(title: String, badge: String? = null, action: String? = null, onAction: () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().padding(top = 28.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        if (badge != null) {
            Spacer(Modifier.width(10.dp))
            Text(
                badge,
                color = Fg.OnAccent,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(CircleShape).background(Fg.Accent).padding(horizontal = 10.dp, vertical = 3.dp),
            )
        }
        Spacer(Modifier.weight(1f))
        if (action != null) {
            Row(
                Modifier.clip(CircleShape).clickable(onClick = onAction).padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Add, null, tint = Fg.Accent, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(4.dp))
                Text(action, color = Fg.Accent, fontSize = 17.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

/** Large rounded card with an optional status strip at the bottom. */
@Composable
fun FgCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    footer: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(28.dp)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Fg.Card)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
    ) {
        Column(Modifier.padding(horizontal = 22.dp, vertical = 20.dp), content = content)
        if (footer != null) {
            Row(
                Modifier.fillMaxWidth().background(Fg.CardHigh).padding(vertical = 14.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
                content = footer,
            )
        }
    }
}

/** "● Blocking" / "Turned off" strip content. */
@Composable
fun RowScope.StatusFooter(active: Boolean, activeText: String = "Blocking", inactiveText: String = "Turned off", activeColor: Color = Fg.Accent) {
    if (active) {
        Box(Modifier.size(18.dp).clip(CircleShape).background(activeColor.copy(alpha = 0.25f)), contentAlignment = Alignment.Center) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(activeColor))
        }
        Spacer(Modifier.width(10.dp))
    }
    Text(if (active) activeText else inactiveText, color = if (active) Fg.Text else Fg.TextDim, fontSize = 16.sp)
}

/** Row used inside cards: leading visual, title/subtitle, trailing content (chevron by default). */
@Composable
fun ListRow(
    title: String,
    subtitle: String? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = { Icon(Icons.Rounded.ChevronRight, null, tint = Fg.TextDim) },
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(16.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 2.dp))
        }
        trailing?.invoke()
    }
}

@Composable
fun Pill(text: String, modifier: Modifier = Modifier, color: Color = Fg.CardHigh, textColor: Color = Fg.Text) {
    Text(
        text,
        color = textColor,
        fontSize = 14.sp,
        modifier = modifier.clip(CircleShape).background(color).padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

/** Cream pill CTA with the green play capsule on the right. */
@Composable
fun CreamCta(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = Icons.Rounded.PlayArrow) {
    Row(
        modifier
            .fillMaxWidth()
            .height(72.dp)
            .clip(RoundedCornerShape(36.dp))
            .background(Fg.Cream)
            .clickable(onClick = onClick)
            .padding(start = 28.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = Fg.OnCream, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        if (icon != null) {
            Box(
                Modifier.size(width = 84.dp, height = 56.dp).clip(RoundedCornerShape(28.dp))
                    .background(Brush.horizontalGradient(listOf(Fg.Accent, Fg.AccentDark))),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, null, tint = Color.White, modifier = Modifier.size(34.dp)) }
        }
    }
}

/** Compact cream button (e.g. "Create Schedule"). */
@Composable
fun CreamButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Box(
        modifier
            .height(64.dp)
            .clip(RoundedCornerShape(32.dp))
            .background(if (enabled) Fg.Cream else Fg.CardHigh)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 36.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (enabled) Fg.OnCream else Fg.TextDim, fontSize = 18.sp, fontWeight = FontWeight.Bold)
    }
}

/** Thick progress ring with centered texts. */
@Composable
fun FocusRing(progress: Float, big: String, small: String, modifier: Modifier = Modifier, size: Dp = 270.dp, color: Color = Fg.Accent) {
    val anim by animateFloatAsState(progress.coerceIn(0f, 1f), label = "ring")
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 40.dp.toPx()
            val inset = stroke / 2
            val arc = Size(this.size.width - stroke, this.size.height - stroke)
            drawArc(Fg.RingTrack, 0f, 360f, false, topLeft = Offset(inset, inset), size = arc, style = Stroke(stroke))
            if (anim >= 0.015f) { // tiny sweeps with a round cap render as a blob
                drawArc(color, -90f, 360f * anim, false, topLeft = Offset(inset, inset), size = arc, style = Stroke(stroke, cap = StrokeCap.Round))
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(big, fontSize = 46.sp, fontWeight = FontWeight.Bold, color = Fg.Text)
            Text(small, fontSize = 17.sp, color = Fg.TextDim, textAlign = TextAlign.Center)
        }
    }
}

/** Segmented usage bar: [segments] are (fraction, color); the rest is track. */
@Composable
fun SegmentBar(segments: List<Pair<Float, Color>>, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().height(10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        var used = 0f
        segments.forEach { (f, c) ->
            val w = f.coerceIn(0.02f, 1f)
            used += w
            Box(Modifier.weight(w).fillMaxHeight().clip(CircleShape).background(c))
        }
        val rest = (1f - used).coerceAtLeast(0.02f)
        Box(Modifier.weight(rest).fillMaxHeight().clip(CircleShape).background(Fg.CardHigh))
    }
}

@Composable
fun AppIcon(packageName: String, size: Dp = 52.dp) {
    val ctx = LocalContext.current
    val bmp: ImageBitmap? by produceState<ImageBitmap?>(null, packageName) {
        value = withContext(Dispatchers.IO) { AppIcons.load(ctx, packageName) }
    }
    val b = bmp
    if (b != null) {
        Image(b, null, Modifier.size(size).clip(RoundedCornerShape(size / 3.4f)))
    } else {
        Box(Modifier.size(size).clip(RoundedCornerShape(size / 3.4f)).background(Fg.CardHigh), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Apps, null, tint = Fg.TextDim)
        }
    }
}

data class NavItem(val route: String, val label: String, val icon: ImageVector)

private val NavBarHeight = 68.dp
private val NavBarBottomGap = 12.dp

/**
 * Space a screen must leave at the bottom so its last item can scroll clear of the floating nav bar
 * (bar + gap + system navigation inset). Bottom-anchored buttons use it as their bottom padding.
 */
val LocalBottomBarSpace = compositionLocalOf { 0.dp }

/** Value for [LocalBottomBarSpace] (call from the shell that draws the bar). */
@Composable
fun bottomBarSpaceFor(): Dp =
    WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + NavBarHeight + NavBarBottomGap + 12.dp

/** One floating, see-through pill holding every destination; screens scroll underneath it. */
@Composable
fun FloatingNavBar(items: List<NavItem>, selected: String?, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(34.dp)
    Row(
        modifier.fillMaxWidth().navigationBarsPadding()
            .padding(start = 14.dp, end = 14.dp, bottom = NavBarBottomGap)
            .height(NavBarHeight)
            .shadow(18.dp, shape, ambientColor = Color.Black, spotColor = Color.Black)
            .clip(shape)
            .background(Fg.NavBg.copy(alpha = 0.86f))
            .border(1.dp, Fg.Stroke, shape)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEach { NavEntry(it, it.route == selected, Modifier.weight(1f), onSelect) }
    }
}

@Composable
private fun NavEntry(item: NavItem, selected: Boolean, modifier: Modifier, onSelect: (String) -> Unit) {
    val color = if (selected) Fg.Accent else Fg.Text
    Column(
        modifier.fillMaxHeight().clip(RoundedCornerShape(26.dp)).clickable { onSelect(item.route) },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        // Selected: a soft accent capsule behind the icon.
        Box(
            Modifier.width(48.dp).height(30.dp).clip(CircleShape)
                .background(if (selected) Fg.Accent.copy(alpha = 0.18f) else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) { Icon(item.icon, item.label, tint = color, modifier = Modifier.size(24.dp)) }
        Text(item.label, color = color, fontSize = 11.sp, maxLines = 1, modifier = Modifier.padding(top = 2.dp))
    }
}
