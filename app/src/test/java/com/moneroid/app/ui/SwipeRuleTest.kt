package com.moneroid.app.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipeRuleTest {
    @Test fun aLittleMoreThanHalfIsEnough() {
        assertTrue(SwipeRule.confirms(0.6f, 0f))
        assertFalse(SwipeRule.confirms(0.5f, 0f))
    }

    @Test fun aFlickIsEnoughButATouchIsNot() {
        assertTrue(SwipeRule.confirms(0.25f, 900f))
        assertFalse(SwipeRule.confirms(0.05f, 3000f))
        assertFalse(SwipeRule.confirms(0.25f, 100f))
    }

    @Test fun pullingBackCancels() = assertFalse(SwipeRule.confirms(0.9f, -900f))
}
