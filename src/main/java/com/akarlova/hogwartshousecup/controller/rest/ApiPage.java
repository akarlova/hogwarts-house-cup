package com.akarlova.hogwartshousecup.controller.rest;

import com.akarlova.hogwartshousecup.service.ServiceException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

import java.util.List;
import java.util.Set;

import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.INVALID_INPUT;

record ApiPage<T>(List<T> content, int page, int size, long totalElements, int totalPages) {

    static <T> ApiPage<T> from(Page<T> page) {
        return new ApiPage<>(page.getContent(), page.getNumber(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }

    static PageRequest request(int page, int size, String sort, Set<String> allowed) {
        String[] parts = sort.split(",", -1);
        if (parts.length != 2 || !allowed.contains(parts[0])) {
            throw new ServiceException(INVALID_INPUT, "Use sort=field,asc or sort=field,desc with a supported field");
        }
        Sort.Direction direction = Sort.Direction.fromOptionalString(parts[1])
                .orElseThrow(() -> new ServiceException(INVALID_INPUT, "Unsupported sort direction"));
        Sort order = Sort.by(direction, parts[0]);
        return PageRequest.of(page, size, parts[0].equals("id") ? order : order.and(Sort.by("id")));
    }
}
