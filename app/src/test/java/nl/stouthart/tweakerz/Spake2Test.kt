package nl.stouthart.tweakerz

import java.math.BigInteger
import java.security.MessageDigest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Spake2Test {
    @Test
    fun fixedPointsAreBoringSsls() { // spake25519.cc's comment gives their coordinates.
        assertEquals(
            BigInteger("31406539342727633121250288103050113562375374900226415211311216773867585644232"), Spake2.M.x)
        assertEquals(
            BigInteger("21177308356423958466833845032658859666296341766942662650232962324899758529114"), Spake2.M.y)
        assertEquals(
            BigInteger("49918732221787544735331783592030787422991506689877079631459872391322455579424"), Spake2.N.x)
        assertEquals(
            BigInteger("54629554431565467720832445949441049581317094546788069926228343916274969994000"), Spake2.N.y)
    }

    @Test
    fun theSamePasswordGivesTheSameKey() {
        val alice = Spake2(true, "123456".toByteArray())
        val bob = Spake2(false, "123456".toByteArray())
        val key = alice.key(bob.message)!!
        assertEquals(64, key.size)
        assertArrayEquals(key, bob.key(alice.message))
    }

    @Test
    fun anotherPasswordGivesAnotherKey() {
        val alice = Spake2(true, "123456".toByteArray())
        val bob = Spake2(false, "123457".toByteArray())
        assertFalse(alice.key(bob.message)!!.contentEquals(bob.key(alice.message)!!))
    }

    @Test
    fun twoAlicesDontAgree() { // The roles matter: each takes the other's mask off.
        val one = Spake2(true, "123456".toByteArray())
        val two = Spake2(true, "123456".toByteArray())
        assertFalse(one.key(two.message)!!.contentEquals(two.key(one.message)!!))
    }

    @Test
    fun aMessageThatIsNoPointGivesNoKey() {
        assertNull(Spake2(true, "123456".toByteArray()).key(ByteArray(32).also { it[0] = 2 }))
        assertNull(Spake2(true, "123456".toByteArray()).key(ByteArray(33)))
    }

    @Test
    fun theScalarHackMakesAMultipleOfEight() {
        repeat(64) {
            val hash = MessageDigest.getInstance("SHA-512").digest(byteArrayOf(it.toByte()))
            val w = Spake2.scalar(hash)
            assertEquals(littleEndian(hash).mod(Curve.L), w.mod(Curve.L))
            assertEquals(BigInteger.ZERO, w.mod(BigInteger.valueOf(8)))
            assertTrue(w < Curve.L.shiftLeft(3))
        }
    }
}
