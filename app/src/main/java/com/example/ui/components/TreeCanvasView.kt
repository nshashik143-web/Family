package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.FamilyMember
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val CARD_WIDTH_DP = 172f
private const val CARD_HEIGHT_DP = 196f
private const val H_GAP_DP = 26f
private const val V_GAP_DP = 56f
private const val CANVAS_PAD_DP = 40f

private data class PositionedNode(
    val member: FamilyMember,
    val xDp: Float,
    val yDp: Float,
    val childIds: List<String>,
)

private data class TreeLayoutResult(
    val nodes: List<PositionedNode>,
    val nodeById: Map<String, PositionedNode>,
    val totalWidthDp: Float,
    val totalHeightDp: Float,
)

private fun computeTreeLayout(members: List<FamilyMember>): TreeLayoutResult {
    if (members.isEmpty()) {
        return TreeLayoutResult(emptyList(), emptyMap(), 0f, 0f)
    }

    val sorted = members.sortedWith(
        compareBy<FamilyMember> { it.sortOrder }.thenBy { it.name.lowercase(Locale.ROOT) }
    )
    val byId = sorted.associateBy { it.id }
    val childrenMap = mutableMapOf<String, MutableList<FamilyMember>>()
    val roots = mutableListOf<FamilyMember>()

    for (m in sorted) {
        val hasValidParent = m.parentId.isNotBlank() && m.parentId != m.id && byId.containsKey(m.parentId)
        if (hasValidParent) {
            childrenMap.getOrPut(m.parentId) { mutableListOf() }.add(m)
        } else {
            roots.add(m)
        }
    }

    val visited = mutableSetOf<String>()
    val subtreeWidth = mutableMapOf<String, Float>()

    fun measureWidth(node: FamilyMember): Float {
        if (!visited.add(node.id)) return CARD_WIDTH_DP
        val kids = childrenMap[node.id].orEmpty().filter { it.id !in visited }
        val kidsWidth = if (kids.isEmpty()) {
            0f
        } else {
            kids.sumOf { measureWidth(it).toDouble() }.toFloat() + H_GAP_DP * (kids.size - 1)
        }
        val w = max(CARD_WIDTH_DP, kidsWidth)
        subtreeWidth[node.id] = w
        return w
    }

    roots.forEach { measureWidth(it) }
    // Any orphan nodes stuck in a cycle become extra roots safely
    sorted.forEach { m ->
        if (m.id !in visited) {
            roots.add(m)
            measureWidth(m)
        }
    }

    val placed = mutableListOf<PositionedNode>()
    val placedSet = mutableSetOf<String>()
    var maxRight = 0f
    var maxBottom = 0f

    fun place(node: FamilyMember, leftX: Float, depth: Int) {
        if (!placedSet.add(node.id)) return
        val w = subtreeWidth[node.id] ?: CARD_WIDTH_DP
        val cardX = leftX + (w - CARD_WIDTH_DP) / 2f
        val cardY = CANVAS_PAD_DP + depth * (CARD_HEIGHT_DP + V_GAP_DP)
        val kids = childrenMap[node.id].orEmpty().filter { it.id !in placedSet }

        placed.add(
            PositionedNode(
                member = node,
                xDp = cardX,
                yDp = cardY,
                childIds = kids.map { it.id },
            )
        )
        maxRight = max(maxRight, cardX + CARD_WIDTH_DP)
        maxBottom = max(maxBottom, cardY + CARD_HEIGHT_DP)

        if (kids.isNotEmpty()) {
            val totalKidsWidth = kids.sumOf { (subtreeWidth[it.id] ?: CARD_WIDTH_DP).toDouble() }.toFloat() +
                H_GAP_DP * (kids.size - 1)
            var cursorX = leftX + (w - totalKidsWidth) / 2f
            for (kid in kids) {
                val kw = subtreeWidth[kid.id] ?: CARD_WIDTH_DP
                place(kid, cursorX, depth + 1)
                cursorX += kw + H_GAP_DP
            }
        }
    }

    var rootCursorX = CANVAS_PAD_DP
    for (root in roots) {
        val rw = subtreeWidth[root.id] ?: CARD_WIDTH_DP
        place(root, rootCursorX, 0)
        rootCursorX += rw + H_GAP_DP * 1.4f
    }

    val nodeById = placed.associateBy { it.member.id }
    return TreeLayoutResult(
        nodes = placed,
        nodeById = nodeById,
        totalWidthDp = maxRight + CANVAS_PAD_DP,
        totalHeightDp = maxBottom + CANVAS_PAD_DP + 72f, // extra space for FAB
    )
}

@Composable
fun TreeCanvasView(
    members: List<FamilyMember>,
    onMemberClick: (FamilyMember) -> Unit,
    modifier: Modifier = Modifier,
) {
    val layout = remember(members) { computeTreeLayout(members) }
    val density = LocalDensity.current
    val connectorColor = MaterialTheme.colorScheme.outline

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
    ) {
        val viewportWidthPx = with(density) { maxWidth.toPx() }
        val viewportHeightPx = with(density) { maxHeight.toPx() }
        val treeWidthPx = with(density) { layout.totalWidthDp.dp.toPx() }
        val treeHeightPx = with(density) { layout.totalHeightDp.dp.toPx() }

        fun computeFitTransform(): Pair<Float, Offset> {
            if (treeWidthPx <= 0f || treeHeightPx <= 0f) return 1f to Offset.Zero
            val fitX = (viewportWidthPx * 0.94f) / treeWidthPx
            val fitY = (viewportHeightPx * 0.88f) / treeHeightPx
            val fitScale = min(fitX, fitY).coerceIn(0.45f, 1.05f)
            val centeredX = (viewportWidthPx - treeWidthPx * fitScale) / 2f
            val topY = max(24f, (viewportHeightPx - treeHeightPx * fitScale) * 0.22f)
            return fitScale to Offset(centeredX, topY)
        }

        var scale by remember { mutableFloatStateOf(1f) }
        var offset by remember { mutableStateOf(Offset.Zero) }
        var hasAutoFitted by remember { mutableStateOf(false) }

        LaunchedEffect(members.size, viewportWidthPx, viewportHeightPx) {
            if (!hasAutoFitted && viewportWidthPx > 0f && treeWidthPx > 0f) {
                val (s, o) = computeFitTransform()
                scale = s
                offset = o
                hasAutoFitted = true
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTransformGestures { centroid, pan, zoom, _ ->
                        val oldScale = scale
                        val newScale = (oldScale * zoom).coerceIn(0.35f, 2.2f)
                        val scaleFactor = newScale / oldScale
                        val newOffset = (offset - centroid) * scaleFactor + centroid + pan
                        scale = newScale
                        offset = newOffset
                    }
                }
        ) {
            Box(
                modifier = Modifier
                    .graphicsLayer(
                        scaleX = scale,
                        scaleY = scale,
                        translationX = offset.x,
                        translationY = offset.y,
                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
                    )
                    .width(layout.totalWidthDp.dp)
                    .height(layout.totalHeightDp.dp)
            ) {
                // Heirloom sepia connector branches with rounded corners
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val strokePx = 2.2.dp.toPx()
                    val radiusPx = 12.dp.toPx()
                    val stroke = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)

                    for (parent in layout.nodes) {
                        val kids = parent.childIds.mapNotNull { layout.nodeById[it] }
                        if (kids.isEmpty()) continue

                        val parentCenterX = (parent.xDp + CARD_WIDTH_DP / 2f).dp.toPx()
                        val parentBottomY = (parent.yDp + CARD_HEIGHT_DP).dp.toPx()
                        val midY = parentBottomY + (V_GAP_DP / 2f).dp.toPx()

                        // Stem down from parent card
                        drawLine(
                            color = connectorColor,
                            start = Offset(parentCenterX, parentBottomY),
                            end = Offset(parentCenterX, midY),
                            strokeWidth = strokePx,
                            cap = StrokeCap.Round
                        )

                        for (kid in kids) {
                            val kidCenterX = (kid.xDp + CARD_WIDTH_DP / 2f).dp.toPx()
                            val kidTopY = kid.yDp.dp.toPx()
                            val dx = kidCenterX - parentCenterX

                            if (kotlin.math.abs(dx) < 2f) {
                                drawLine(
                                    color = connectorColor,
                                    start = Offset(parentCenterX, midY),
                                    end = Offset(kidCenterX, kidTopY),
                                    strokeWidth = strokePx,
                                    cap = StrokeCap.Round
                                )
                            } else {
                                val r = min(radiusPx, kotlin.math.abs(dx) / 2f)
                                val dir = if (dx > 0f) 1f else -1f
                                val path = Path().apply {
                                    moveTo(parentCenterX, midY)
                                    lineTo(kidCenterX - r * dir, midY)
                                    quadraticTo(
                                        kidCenterX,
                                        midY,
                                        kidCenterX,
                                        midY + r
                                    )
                                    lineTo(kidCenterX, kidTopY)
                                }
                                drawPath(path = path, color = connectorColor, style = stroke)
                            }
                        }
                    }
                }

                // Member cards positioned at computed coordinates
                for (node in layout.nodes) {
                    TreeMemberCard(
                        member = node.member,
                        onClick = { onMemberClick(node.member) },
                        modifier = Modifier
                            .offset {
                                IntOffset(
                                    x = node.xDp.dp.toPx().roundToInt(),
                                    y = node.yDp.dp.toPx().roundToInt(),
                                )
                            }
                            .width(CARD_WIDTH_DP.dp)
                            .height(CARD_HEIGHT_DP.dp)
                    )
                }
            }
        }

        // Compact floating zoom toolbar (bottom-start, safe 48dp touch targets)
        Surface(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 16.dp, bottom = 20.dp),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.94f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            shadowElevation = 4.dp,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 4.dp)
            ) {
                IconButton(
                    onClick = { scale = (scale * 0.85f).coerceIn(0.35f, 2.2f) },
                    modifier = Modifier.testTag("tree_zoom_out_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Remove,
                        contentDescription = stringResource(R.string.action_zoom_out),
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(
                    onClick = {
                        val (s, o) = computeFitTransform()
                        scale = s
                        offset = o
                    },
                    modifier = Modifier.testTag("tree_fit_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CenterFocusStrong,
                        contentDescription = stringResource(R.string.action_fit_tree),
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
                IconButton(
                    onClick = { scale = (scale * 1.18f).coerceIn(0.35f, 2.2f) },
                    modifier = Modifier.testTag("tree_zoom_in_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = stringResource(R.string.action_zoom_in),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun TreeMemberCard(
    member: FamilyMember,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .testTag("member_card_${member.id}")
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shadowElevation = 5.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            MemberAvatar(
                name = member.name,
                photoDataUrl = member.photoDataUrl,
                size = 82.dp,
                borderWidth = 3.dp,
                borderColor = MaterialTheme.colorScheme.surfaceContainerLow
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = member.name,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    lineHeight = 19.sp
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            if (member.years.isNotBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = member.years,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
            }
            if (member.spouse.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Favorite,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(11.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = member.spouse,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
