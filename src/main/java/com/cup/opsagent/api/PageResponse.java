package com.cup.opsagent.api;

import java.util.List;

public record PageResponse<T>(
        List<T> items,
        int page,
        int size,
        long totalItems,
        long totalPages
) {
    public PageResponse {
        items = items == null ? List.of() : List.copyOf(items);
    }

    public static <T> PageResponse<T> of(List<T> items, PageParameters page, long totalItems) {
        long totalPages = totalItems == 0 ? 0 : ((totalItems - 1) / page.size()) + 1;
        return new PageResponse<>(items, page.page(), page.size(), totalItems, totalPages);
    }
}
