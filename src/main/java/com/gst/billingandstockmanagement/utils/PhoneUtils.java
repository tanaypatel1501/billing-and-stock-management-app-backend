package com.gst.billingandstockmanagement.utils;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public final class PhoneUtils {

    // 10 to 13 digits, optional leading +, spaces or hyphens allowed, max 20 characters
    private static final String PATTERN = "^(?=(?:\\D*\\d){10,13}\\D*$)\\+?[0-9 \\-]{10,19}$";

    private PhoneUtils() {}

    public static String normalize(String phone) {
        if (phone == null || phone.isBlank()) return null;
        String value = phone.trim();
        if (!value.matches(PATTERN)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a valid phone number");
        }
        return value;
    }
}