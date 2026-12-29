/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.penguin.browser.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Line icons on a 24-unit square. */
enum class Glyph(val d: String) {
    START("M5,5 h5 v5 h-5 Z M14,5 h5 v5 h-5 Z M5,14 h5 v5 h-5 Z M14,14 h5 v5 h-5 Z"),
    FILTER("M4.5,7 H19.5 M7.5,12 H16.5 M10.5,17 H13.5"),
    BACK("M14.5,5 L7.5,12 L14.5,19"),
    FORWARD("M9.5,5 L16.5,12 L9.5,19"),
    SIDE("M6,5 h12 a2,2 0 0 1 2,2 v10 a2,2 0 0 1 -2,2 h-12 a2,2 0 0 1 -2,-2 v-10 a2,2 0 0 1 2,-2 Z M9.5,5 V19"),
    TABS("M4,9 a2.5,2.5 0 0 1 2.5,-2.5 h7 a2.5,2.5 0 0 1 2.5,2.5 v8 a2.5,2.5 0 0 1 -2.5,2.5 h-7 a2.5,2.5 0 0 1 -2.5,-2.5 Z M8.5,3.8 h8 a3.6,3.6 0 0 1 3.6,3.6 v8.4"),
    MENU("M4,8 h9 M18.5,8 h1.5 M13,8 a2.7,2.7 0 1 0 5.4,0 a2.7,2.7 0 1 0 -5.4,0 M4,16 h1.5 M11,16 h9 M5.6,16 a2.7,2.7 0 1 0 5.4,0 a2.7,2.7 0 1 0 -5.4,0"),
    RELOAD("M19,12 a7,7 0 1 1 -2.2,-5.1 M17.2,3.2 V7.2 H13.2"),
    CLOSE("M6,6 L18,18 M18,6 L6,18"),
    ADD("M12,5 V19 M5,12 H19"),
    CHECK("M5,12.5 L10,17.5 L19,7"),
    SHARE("M8.2,10.8 L15.8,6.7 M8.2,13.2 L15.8,17.3 M3.4,12 a2.6,2.6 0 1 0 5.2,0 a2.6,2.6 0 1 0 -5.2,0 M15.4,5.5 a2.6,2.6 0 1 0 5.2,0 a2.6,2.6 0 1 0 -5.2,0 M15.4,18.5 a2.6,2.6 0 1 0 5.2,0 a2.6,2.6 0 1 0 -5.2,0"),
    BOOKMARK("M7,4.5 h10 a1,1 0 0 1 1,1 V20 L12,15.6 L6,20 V5.5 a1,1 0 0 1 1,-1 Z"),
    LIBRARY("M5,4.5 v15 M9.5,4.5 v15 M14,5 L18.8,19.2"),
    READER("M5,6 H19 M5,10 H19 M5,14 H19 M5,18 H13"),
    READING("M3.5,14 a3.5,3.5 0 1 0 7,0 a3.5,3.5 0 1 0 -7,0 M13.5,14 a3.5,3.5 0 1 0 7,0 a3.5,3.5 0 1 0 -7,0 M10.5,13.4 q1.5,-1.2 3,0 M3.7,12.6 L6,6.5 M20.3,12.6 L18,6.5"),
    FIND("M4.5,10.5 a6,6 0 1 0 12,0 a6,6 0 1 0 -12,0 M15,15 L20,20"),
    DESKTOP("M4.5,5 h15 a1,1 0 0 1 1,1 v9 a1,1 0 0 1 -1,1 h-15 a1,1 0 0 1 -1,-1 v-9 a1,1 0 0 1 1,-1 Z M8,20 H16 M12,16 V20"),
    SHIELD("M12,3.5 L19,6 V11.5 C19,16 16,19 12,20.8 C8,19 5,16 5,11.5 V6 Z"),
    LOCK("M7,10.5 h10 a1.5,1.5 0 0 1 1.5,1.5 v6 a1.5,1.5 0 0 1 -1.5,1.5 h-10 a1.5,1.5 0 0 1 -1.5,-1.5 v-6 a1.5,1.5 0 0 1 1.5,-1.5 Z M8.5,10.5 V8 a3.5,3.5 0 0 1 7,0 V10.5"),
    OPEN_LOCK("M7,10.5 h10 a1.5,1.5 0 0 1 1.5,1.5 v6 a1.5,1.5 0 0 1 -1.5,1.5 h-10 a1.5,1.5 0 0 1 -1.5,-1.5 v-6 a1.5,1.5 0 0 1 1.5,-1.5 Z M8.5,10.5 V7.5 a3.5,3.5 0 0 1 6.6,-1.6"),
    MASK("M3.5,9 C8,6.8 16,6.8 20.5,9 C20.5,15 18,17 15.5,16.6 C13.6,16.3 13,14.5 12,14.5 C11,14.5 10.4,16.3 8.5,16.6 C6,17 3.5,15 3.5,9 Z M7.2,11.6 q1.6,-1 3,0.4 M16.8,11.6 q-1.6,-1 -3,0.4"),
    LISTEN("M4,9.5 v5 h3.5 L12,18.5 V5.5 L7.5,9.5 Z M15.5,9 a4.2,4.2 0 0 1 0,6 M18.2,6.4 a8,8 0 0 1 0,11.2"),
    PAUSE("M8.5,5.5 V18.5 M15.5,5.5 V18.5"),
    TRANSLATE("M4,6.5 H13 M8.5,4 V6.5 M11.3,6.5 C10.6,10.5 7.8,13.5 4.5,15 M6,9.5 C7.2,12 9.2,13.8 11.4,14.8 M12,20 L16,10.5 L20,20 M13.4,17 H18.6"),
    ERASE("M4.5,14 L12.5,6 a1.6,1.6 0 0 1 2.2,0 L18.6,9.9 a1.6,1.6 0 0 1 0,2.2 L11.7,19 H8.8 L4.5,14.8 Z M9,9.6 L15,15.6 M13.5,19 H20"),
    BELL("M6,16.5 C7.4,15 7.2,13 7.2,10.6 a4.8,4.8 0 0 1 9.6,0 C16.8,13 16.6,15 18,16.5 Z M10.3,19.3 a2,2 0 0 0 3.4,0"),
    PRINT("M7.5,9 V4.5 h9 V9 M7.5,16 H5.5 a1.5,1.5 0 0 1 -1.5,-1.5 v-4 A1.5,1.5 0 0 1 5.5,9 h13 a1.5,1.5 0 0 1 1.5,1.5 v4 a1.5,1.5 0 0 1 -1.5,1.5 H16.5 M7.5,13.5 h9 v6 h-9 Z"),
    PEN("M5,19 L6,15 L15.7,5.3 a1.7,1.7 0 0 1 2.4,0 L18.7,5.9 a1.7,1.7 0 0 1 0,2.4 L9,18 Z M14,7 L17,10"),
    HOME("M4.5,11.5 L12,5 L19.5,11.5 M6.5,10 V19 H17.5 V10 M12,12 V16.4 M9.8,14.2 H14.2"),
    HIDE("M4,6 H20 M4,18 H20 M12,9 V14.6 M9.4,12.4 L12,15 L14.6,12.4"),
    MOON("M19,14.2 A7.6,7.6 0 0 1 9.8,5 A7.6,7.6 0 1 0 19,14.2 Z"),
    TEXT("M3.5,18.5 L8.5,6 L13.5,18.5 M5.2,14.5 H11.8 M15,18.5 L18,11 L21,18.5 M16,16.2 H20"),
    DOWNLOAD("M12,4.5 V15 M7.5,11 L12,15.4 L16.5,11 M5,19.2 H19"),
    GEAR("M9.2,12 a2.8,2.8 0 1 0 5.6,0 a2.8,2.8 0 1 0 -5.6,0 M12,3.8 V6 M12,18 V20.2 M3.8,12 H6 M18,12 H20.2 M6.2,6.2 L7.8,7.8 M16.2,16.2 L17.8,17.8 M17.8,6.2 L16.2,7.8 M7.8,16.2 L6.2,17.8"),
    HISTORY("M4.8,8 A8,8 0 1 1 4,12 M4.4,4.4 V8.2 H8.2 M12,8 V12.4 L15,14.2"),
    PIN("M9,4.5 H15 L14.4,10 L17,13 H7 L9.6,10 Z M12,13 V19.5"),
    PERSON("M8.5,8.5 a3.5,3.5 0 1 0 7,0 a3.5,3.5 0 1 0 -7,0 M5,19.5 C5.6,15.8 8.4,14.4 12,14.4 C15.6,14.4 18.4,15.8 19,19.5"),
    CODE("M8.5,7 L3.5,12 L8.5,17 M15.5,7 L20.5,12 L15.5,17"),
    COPY("M9.5,8.5 h8 a1.5,1.5 0 0 1 1.5,1.5 v8 a1.5,1.5 0 0 1 -1.5,1.5 h-8 a1.5,1.5 0 0 1 -1.5,-1.5 v-8 a1.5,1.5 0 0 1 1.5,-1.5 Z M5,15 V6.5 A1.5,1.5 0 0 1 6.5,5 H15"),
    UP("M6,14.5 L12,8.5 L18,14.5"),
    DOWN("M6,9.5 L12,15.5 L18,9.5"),
    PUZZLE("M10,5.5 a2,2 0 0 1 4,0 V7 H17.5 a1,1 0 0 1 1,1 V11 H17 a2,2 0 0 0 0,4 h1.5 V18.5 a1,1 0 0 1 -1,1 H14 V18 a2,2 0 0 0 -4,0 v1.5 H6.5 a1,1 0 0 1 -1,-1 V15 H7 a2,2 0 0 0 0,-4 H5.5 V8 a1,1 0 0 1 1,-1 H10 Z"),
    TRASH("M5,7 H19 M9.5,7 V4.8 H14.5 V7 M7,7 L7.8,19.5 H16.2 L17,7 M10.2,10.5 V16 M13.8,10.5 V16"),
}

@Composable
fun Icon(glyph: Glyph, size: Dp = 24.dp, tint: Color, modifier: Modifier = Modifier) {
    val path = remember(glyph) { PathParser().parsePathString(glyph.d).toPath() }
    Canvas(modifier.size(size)) {
        scale(this.size.width / 24f, Offset.Zero) {
            drawPath(path, tint, style = Stroke(1.7f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
