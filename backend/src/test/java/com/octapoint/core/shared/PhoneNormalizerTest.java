package com.octapoint.core.shared;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class PhoneNormalizerTest {

    @Test
    void normalizesValidVietnameseMobileFormatsToPlus84() {
        assertEquals("+84901234567", PhoneNormalizer.normalizeVnPhoneOrNull("0901234567"));
        assertEquals("+84901234567", PhoneNormalizer.normalizeVnPhoneOrNull(" 090-123.4567 "));
        assertEquals("+84901234567", PhoneNormalizer.normalizeVnPhoneOrNull("84901234567"));
        assertEquals("+84901234567", PhoneNormalizer.normalizeVnPhoneOrNull("+84 901 234 567"));
        assertEquals("+84381234567", PhoneNormalizer.normalizeVnPhoneOrNull("0381234567"));
        assertEquals("+84561234567", PhoneNormalizer.normalizeVnPhoneOrNull("0561234567"));
        assertEquals("+84701234567", PhoneNormalizer.normalizeVnPhoneOrNull("0701234567"));
        assertEquals("+84811234567", PhoneNormalizer.normalizeVnPhoneOrNull("0811234567"));
    }

    @Test
    void rejectsInvalidPhonesAndLeavesNonPhoneCustomerIdsUntouched() {
        assertNull(PhoneNormalizer.normalizeVnPhoneOrNull("CUST-001"));
        assertNull(PhoneNormalizer.normalizeVnPhoneOrNull("0123456789"));
        assertNull(PhoneNormalizer.normalizeVnPhoneOrNull("090123456"));
        assertNull(PhoneNormalizer.normalizeVnPhoneOrNull(""));
        assertNull(PhoneNormalizer.normalizeVnPhoneOrNull(null));

        assertEquals("CUST-001", PhoneNormalizer.normalizeCustomerId(" CUST-001 "));
        assertEquals("+84901234567", PhoneNormalizer.normalizeCustomerId("0901234567"));
    }

    @Test
    void expandsPhoneAliasesForLegacyLookup() {
        assertEquals(List.of("+84901234567", "0901234567", "84901234567"),
                PhoneNormalizer.phoneAliases("+84901234567"));
        assertEquals(List.of("+84901234567", "0901234567", "84901234567"),
                PhoneNormalizer.phoneAliases("0901234567"));
        assertEquals(List.of("CUST-001"), PhoneNormalizer.phoneAliases(" CUST-001 "));
    }
}
