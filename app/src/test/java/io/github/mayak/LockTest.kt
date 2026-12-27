package io.github.mayak

import io.github.mayak.core.Seal
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LockTest {
    @Test fun passcodeVerifierHoldsAndHides() {
        val code = Seal.newCode()
        assertTrue(code.length == 6 && code.all { it.isDigit() })
        val v = Seal.makeLock(code)
        assertFalse("the passcode itself is not in the verifier", v.contains(code))
        assertTrue(Seal.checkLock(v, code))
        assertFalse(Seal.checkLock(v, "000000"))
        assertFalse(Seal.checkLock("junk", code))
        assertNotEquals("a fresh salt each time", v, Seal.makeLock(code))
    }
}