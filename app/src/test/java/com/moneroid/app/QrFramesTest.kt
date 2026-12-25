package com.moneroid.app

import com.moneroid.app.ui.QrFrames
import com.moneroid.app.ui.encodeQr
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QrFramesTest {
    @Test fun decodesWhatReceiveEncodes() {
        val text = "monero:5AbcDef?tx_amount=1.25&tx_description=Coffee"
        val m = encodeQr(text)!!
        val scale = 6
        val margin = 40
        val w = m.width * scale + 2 * margin + 100 // landscape, like camera frames
        val h = m.height * scale + 2 * margin
        val y = ByteArray(w * h) { 0xFF.toByte() }
        for (yy in 0 until m.height * scale) for (xx in 0 until m.width * scale) {
            if (m[xx / scale, yy / scale]) y[(margin + yy) * w + margin + 50 + xx] = 0
        }
        assertEquals(text, QrFrames.decode(y, w, h))
        assertNull(QrFrames.decode(ByteArray(w * h) { 0x7F }, w, h))
    }

    @Test fun viewfinderRotatesClockwise() {
        // 2×2 frame: top-left dark, rest light. Rotated 90° clockwise, dark goes top-right.
        val y = byteArrayOf(0, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte())
        val px = QrFrames.viewfinder(y, 2, 2, 90, 2)
        assertEquals(0xFF000000.toInt(), px[1])
        assertEquals(-1, px[0])
    }
}
