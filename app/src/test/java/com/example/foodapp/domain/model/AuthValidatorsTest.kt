package com.example.foodapp.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthValidatorsTest {

    @Test
    fun emailValidation_handlesTrimLowercaseAndInvalidCases() {
        assertEquals("user@example.com", AuthValidators.normalizeEmail("  User@Example.COM "))
        assertTrue(AuthValidators.isValidEmail("khach.hang+01@lovefood.vn"))
        assertFalse(AuthValidators.isValidEmail(""))
        assertFalse(AuthValidators.isValidEmail("no-at-sign.com"))
        assertFalse(AuthValidators.isValidEmail("user@domain"))
        assertFalse(AuthValidators.isValidEmail("user name@example.com"))
    }

    @Test
    fun passwordValidation_enforcesMinLengthAndRejectsControlChars() {
        assertTrue(AuthValidators.isValidPassword("123456"))
        assertTrue(AuthValidators.isValidPassword("Pass@2026!"))
        assertFalse(AuthValidators.isValidPassword("12345"))
        assertFalse(AuthValidators.isValidPassword("12345\n"))
    }

    @Test
    fun namePhoneAddressNoteValidation_coversVietnameseAndBoundaries() {
        assertTrue(AuthValidators.isValidName("Nguyễn Văn An"))
        assertFalse(AuthValidators.isValidName("A"))
        assertFalse(AuthValidators.isValidName("   "))

        assertTrue(AuthValidators.isValidPhone("", required = false))
        assertFalse(AuthValidators.isValidPhone("", required = true))
        assertTrue(AuthValidators.isValidPhone("0901234567", required = true))
        assertTrue(AuthValidators.isValidPhone("+84 901 234 567", required = true))
        assertFalse(AuthValidators.isValidPhone("12345", required = true))
        assertFalse(AuthValidators.isValidPhone("09012abc67", required = true))

        assertTrue(AuthValidators.isValidAddressLine("125 Nguyễn Thị Minh Khai, Q.1"))
        assertFalse(AuthValidators.isValidAddressLine("Q.1"))
        assertTrue(AuthValidators.isValidAddressNote("Gọi trước khi giao\nTầng 3"))
        assertFalse(AuthValidators.isValidAddressNote("a".repeat(201)))
    }
}
