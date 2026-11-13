package com.certgen.v2.service;

import com.certgen.v2.dto.LayoutDefinitionDto;
import com.certgen.v2.dto.LayoutElementDto;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

@Service
public class TemplateValidationService {

    public record ValidationResult(boolean valid, List<String> errors, List<String> warnings) {
        public static ValidationResult success(List<String> warnings) {
            return new ValidationResult(true, List.of(), warnings != null ? warnings : List.of());
        }

        public static ValidationResult failure(List<String> errors, List<String> warnings) {
            return new ValidationResult(false, errors != null ? errors : List.of(), warnings != null ? warnings : List.of());
        }
    }

    public ValidationResult validateLayout(LayoutDefinitionDto layout) {
        List<String> errors = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        if (layout == null) {
            errors.add("Layout definition is missing.");
            return ValidationResult.failure(errors, warnings);
        }

        if (layout.getElements() == null || layout.getElements().isEmpty()) {
            errors.add("Layout must contain at least one element.");
            return ValidationResult.failure(errors, warnings);
        }

        boolean hasRecipientName = false;
        boolean hasQrCode = false;

        for (int i = 0; i < layout.getElements().size(); i++) {
            LayoutElementDto element = layout.getElements().get(i);
            String elemPrefix = "Element [" + (element.getId() != null ? element.getId() : "#" + i) + "]: ";

            if (element.getX() < 0.0f || element.getX() > 1.0f) {
                errors.add(elemPrefix + "X coordinate (" + element.getX() + ") must be normalized between 0.0 and 1.0.");
            }
            if (element.getY() < 0.0f || element.getY() > 1.0f) {
                errors.add(elemPrefix + "Y coordinate (" + element.getY() + ") must be normalized between 0.0 and 1.0.");
            }
            if (element.getWidth() <= 0.0f) {
                errors.add(elemPrefix + "Width must be greater than 0.");
            }
            if (element.getHeight() <= 0.0f) {
                errors.add(elemPrefix + "Height must be greater than 0.");
            }

            String type = element.getType() != null ? element.getType().toLowerCase() : "text";
            String key = element.getKey() != null ? element.getKey().toLowerCase() : "";

            if ("recipient_name".equals(key)) {
                hasRecipientName = true;
            }
            if ("qr_code".equals(type) || "qrcode".equals(type) || "qr_code".equals(key) || "verification_url".equals(key)) {
                hasQrCode = true;
            }
        }

        if (!hasRecipientName) {
            warnings.add("Layout does not have a designated 'recipient_name' placeholder.");
        }
        if (!hasQrCode) {
            warnings.add("Layout does not have a 'qr_code' verification element. Public verification via QR will not be possible on printed certificates.");
        }

        if (!errors.isEmpty()) {
            return ValidationResult.failure(errors, warnings);
        }

        return ValidationResult.success(warnings);
    }
}

