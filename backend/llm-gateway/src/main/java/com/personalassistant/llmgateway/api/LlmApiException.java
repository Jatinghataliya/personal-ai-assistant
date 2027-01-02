package com.personalassistant.llmgateway.api;

import org.springframework.http.HttpStatus;

public class LlmApiException extends RuntimeException {
    private final HttpStatus status;
    private final String code;
    private final String safeDetail;

    public LlmApiException(HttpStatus status, String code, String safeDetail) {
        super(safeDetail);
        this.status = status;
        this.code = code;
        this.safeDetail = safeDetail;
    }

    public HttpStatus status() { return status; }
    public String code() { return code; }
    public String safeDetail() { return safeDetail; }
}
