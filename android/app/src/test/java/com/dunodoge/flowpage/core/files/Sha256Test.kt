package com.dunodoge.flowpage.core.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** Stable SHA-256 content hashing used by snapshot integrity + sync dedup (task 8.1). */
class Sha256Test {

    @Test
    fun matchesKnownVector() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            sha256Hex("abc".toByteArray()),
        )
    }

    @Test
    fun equalContentEqualHashAndDistinctContentDistinctHash() {
        assertEquals(sha256Hex("same".toByteArray()), sha256Hex("same".toByteArray()))
        assertNotEquals(sha256Hex("a".toByteArray()), sha256Hex("b".toByteArray()))
        assertNotEquals(sha256Hex(ByteArray(0)), sha256Hex("x".toByteArray()))
    }
}