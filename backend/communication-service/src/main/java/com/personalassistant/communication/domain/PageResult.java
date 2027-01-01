package com.personalassistant.communication.domain;

import java.util.List;

public record PageResult<T>(List<T> data, Page page) {
    public PageResult {
        data = List.copyOf(data);
    }

    public record Page(int number, int size, long totalElements, int totalPages) {
    }

    public static <T> PageResult<T> of(List<T> data, int number, int size, long totalElements) {
        int pages = (int) Math.ceil((double) totalElements / size);
        return new PageResult<>(data, new Page(number, size, totalElements, pages));
    }
}
