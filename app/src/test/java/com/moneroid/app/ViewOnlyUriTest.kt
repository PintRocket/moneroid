package com.moneroid.app

import com.moneroid.app.wallet.ViewOnlyUri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ViewOnlyUriTest {
    private val key = "0a".repeat(32)

    @Test fun roundTrips() {
        val p = ViewOnlyUri.parse(ViewOnlyUri.build("5abc", key, 1234))!!
        assertEquals("5abc", p.address)
        assertEquals(key, p.viewKey)
        assertEquals(1234L, p.height)
    }

    @Test fun heightIsOptionalButKeyIsNot() {
        assertEquals(null, ViewOnlyUri.parse("monero_wallet:5abc?view_key=$key")!!.height)
        assertNull(ViewOnlyUri.parse("monero_wallet:5abc?height=1"))
        assertNull(ViewOnlyUri.parse("monero_wallet:5abc?view_key=${key}ff"))
        assertNull(ViewOnlyUri.parse("monero_wallet:5abc?view_key=$key&height=-1"))
        assertNull(ViewOnlyUri.parse("monero:5abc?view_key=$key"))
    }
}
