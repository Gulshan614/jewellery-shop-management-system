package com.myhourly.jewellery.payment.controller;

import com.myhourly.jewellery.common.exception.BusinessValidationException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** One trusted server-side recipient per shop. No checkout can override it. */
@Component
@ConditionalOnProperty(name="payment.personal-upi.enabled", havingValue="true")
public class ShopReceiver {
    static final String UPI = "[A-Za-z0-9][A-Za-z0-9._-]*@[A-Za-z0-9][A-Za-z0-9.-]*";
    private final Path file;

    public ShopReceiver(@Value("${payment.personal-upi.receiver-file:}") String path) {
        file = path.isBlank() ? null : Path.of(path).toAbsolutePath();
    }

    synchronized String current() {
        if (file == null) throw new BusinessValidationException("Configure the private shop receiver file first.");
        if (Files.notExists(file)) return null;
        try {
            String upi = Files.readString(file).strip();
            if (upi.length() <= 255 && upi.matches(UPI)) return upi;
        } catch (IOException ignored) {
            // Never disclose local paths in an API response.
        }
        throw new BusinessValidationException("Shop receiver configuration unavailable.");
    }

    String required() {
        String upi = current();
        if (upi == null) throw new BusinessValidationException("Set up the shop UPI ID first.");
        return upi;
    }

    synchronized String register(String upi) {
        if (current() != null) throw new BusinessValidationException("Shop UPI ID already configured.");
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, upi, StandardOpenOption.CREATE_NEW);
            return upi;
        } catch (IOException e) {
            throw new BusinessValidationException("Could not save the shop UPI ID. Refresh and check setup.");
        }
    }
}
