package com.ruoyi.common.exception;

import java.util.Map;

public class MetadataValidationException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    private final Map<String, String> errors;

    public MetadataValidationException(Map<String, String> errors) {
        super(String.join("；", errors.values()));
        this.errors = Map.copyOf(errors);
    }

    public Map<String, String> getErrors() {
        return errors;
    }
}
