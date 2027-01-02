package ink.qingwu.changting.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*

private data class TabItem(val label: String, val filled: ImageVector, val outlined: ImageVector)

@Composable
internal fun OriginalBottomBar(selected: Int, unread: Int, onSelect: (Int) -> Unit) {
    val items = listOf(
        TabItem("消息", Icons.Filled.ChatBubble, Icons.Outlined.ChatBubbleOutline),
        TabItem("通讯录", Icons.Filled.People, Icons.Outlined.People),
        TabItem("发现", Icons.Filled.Explore, Icons.Outlined.Explore),
        TabItem("我", Icons.Filled.Person, Icons.Outlined.Person)
    )
    Column(Modifier.fillMaxWidth().background(WeColors.BottomBar).navigationBarsPadding().padding(bottom = 10.dp)) {
        HorizontalDivider(thickness = 0.6.dp, color = WeColors.Divider)
        Row(Modifier.fillMaxWidth().selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
            items.forEachIndexed { index, item ->
                val sel = selected == index
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .selectable(selected = sel, role = Role.Tab) { onSelect(index) }
                        .heightIn(min = 60.dp).padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center
                ) {
                    Box {
                        Icon(
                            imageVector = if (sel) item.filled else item.outlined,
                            contentDescription = null,
                            tint = if (sel) WeColors.Action else WeColors.TextSecondary,
                            modifier = Modifier.size(26.dp)
                        )
                        if (index == 0 && unread > 0) {
                            UnreadBadge(unread, Modifier.align(Alignment.TopEnd).offset(x = 10.dp, y = (-4).dp))
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = item.label,
                        fontSize = 12.sp,
                        color = if (sel) WeColors.Action else WeColors.TextSecondary,
                        fontWeight = if (sel) FontWeight.Medium else FontWeight.Normal
                    )
                }
            }
        }
    }
}

@Composable
internal fun OriginalTopBar(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    wideActions: Boolean = false,
    right: @Composable RowScope.() -> Unit = {}
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(WeColors.BarBg)
            .statusBarsPadding()
    ) {
        Box(modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            if (onBack != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .size(48.dp)
                        .clickable(onClick = onBack),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "返回",
                        tint = WeColors.TextPrimary,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
            Column(
                modifier = Modifier.align(Alignment.Center).padding(horizontal = if (wideActions) 100.dp else 56.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = title,
                    color = WeColors.TextPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        color = WeColors.TextSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Row(
                modifier = Modifier.align(Alignment.CenterEnd).padding(end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = right
            )
        }
    }
}

@Composable
internal fun OriginalBadge(count: Int, modifier: Modifier = Modifier) {
    if (count <= 0) return
    val diameter = when {
        count < 10 -> 18.dp
        count < 100 -> 20.dp
        else -> 22.dp
    }
    // Keep the label inside the circle even with a large system font scale.
    val labelSize = with(LocalDensity.current) { (if (count > 99) 10.dp else 11.dp).toSp() }
    Box(
        modifier = modifier.requiredSize(diameter).background(WeColors.Badge, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = if (count > 99) "99+" else count.toString(),
            color = Color.White,
            fontSize = labelSize,
            lineHeight = labelSize,
            softWrap = false,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}

@Composable
internal fun OriginalDivider(indent: Dp = 0.dp) {
    HorizontalDivider(
        modifier = Modifier.padding(start = indent),
        thickness = 0.6.dp,
        color = WeColors.Divider
    )
}

@Composable
internal fun OriginalSettingsLink(icon: ImageVector, title: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 60.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = WeColors.Action, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(16.dp))
        Text(title, color = WeColors.TextPrimary, fontSize = 16.sp)
        Spacer(Modifier.width(8.dp))
        Text(value, modifier = Modifier.weight(1f), textAlign = TextAlign.End, maxLines = 1,
            overflow = TextOverflow.Ellipsis, fontSize = 13.sp, color = WeColors.TextSecondary)
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = WeColors.TextHint)
    }
}

@Composable
internal fun OriginalDetailRow(label: String, value: String, click: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().background(WeColors.ListBg)
        .then(if (click == null) Modifier else Modifier.clickable(onClick = click))
        .heightIn(min = 58.dp).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 16.sp)
        Text(value, Modifier.weight(1f).padding(start = 12.dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End, color = WeColors.TextSecondary, fontSize = 14.sp)
        if (click != null) Icon(Icons.Outlined.ChevronRight, null, tint = WeColors.TextHint)
    }
    WeDivider(16.dp)
}
