package com.akshaykadam.pixelboard.extension.emoji;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class GboardCandidatePillStyleTest {

    @Test
    public void pillFillColor_keepsRgbAndReplacesAlpha() {
        int fill = GboardCandidatePillStyle.pillFillColor(0xFFEDE0DC);
        assertEquals(GboardCandidatePillStyle.FILL_ALPHA, fill >>> 24);
        assertEquals(0xEDE0DC, fill & 0x00FFFFFF);
    }

    @Test
    public void pillFillColor_ignoresSourceAlpha() {
        int fill = GboardCandidatePillStyle.pillFillColor(0x80112233);
        assertEquals(GboardCandidatePillStyle.FILL_ALPHA, fill >>> 24);
        assertEquals(0x112233, fill & 0x00FFFFFF);
    }

    @Test
    public void apply_ignoresNonViewHolders() {
        GboardCandidatePillStyle.apply(new Object(), 3);
        GboardCandidatePillStyle.apply(null, 3);
    }
}
