package com.nju.lawarg.common;

import java.util.List;

public record PageView<T>(List<T> items, int page, int pageSize, long total) {
    public static <T> PageView<T> of(PageRequest request, List<T> items, long total) {
        return new PageView<>(List.copyOf(items), request.page(), request.pageSize(), total);
    }
}
