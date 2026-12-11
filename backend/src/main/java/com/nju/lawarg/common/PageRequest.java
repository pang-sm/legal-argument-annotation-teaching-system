package com.nju.lawarg.common;

public record PageRequest(int page, int pageSize) {
    public PageRequest {
        if (page < 1 || pageSize < 1 || pageSize > 100) {
            throw ApiException.unprocessable("INVALID_PAGE", "页码必须大于 0，每页数量须为 1～100");
        }
    }

    public static PageRequest parse(String page, String pageSize) {
        try {
            return new PageRequest(Integer.parseInt(page), Integer.parseInt(pageSize));
        } catch (NumberFormatException e) {
            throw ApiException.unprocessable("INVALID_PAGE", "页码和每页数量必须为整数");
        }
    }

    public long offset() {
        return ((long) page - 1) * pageSize;
    }
}
