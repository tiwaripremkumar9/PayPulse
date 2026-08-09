package com.techviz.exception;

import java.time.LocalDateTime;
import java.util.Map;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class ErrorResponse {

    private int status;
    private String message;
    private LocalDateTime timestamp;

    // Populated only for validation failures: field name -> error message
    private Map<String, String> fieldErrors;
}
