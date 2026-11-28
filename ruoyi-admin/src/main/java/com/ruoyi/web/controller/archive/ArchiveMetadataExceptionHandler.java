package com.ruoyi.web.controller.archive;

import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.exception.MetadataValidationException;
import java.util.Map;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = ArchiveController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ArchiveMetadataExceptionHandler {
    @ExceptionHandler(MetadataValidationException.class)
    public AjaxResult validation(MetadataValidationException exception) {
        AjaxResult result = AjaxResult.error(exception.getMessage());
        result.put("data", Map.of("errors", exception.getErrors()));
        return result;
    }
}
