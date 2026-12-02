package com.example.courtbooking.court;

import com.example.courtbooking.common.PageResponse;
import com.example.courtbooking.court.dto.CourtRequest;
import com.example.courtbooking.court.dto.CourtResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;

@Tag(name = "Court")
@RestController
@RequestMapping("/api/courts")
@RequiredArgsConstructor
public class CourtController {
    private final CourtService courtService;

    @Operation(summary = "List active courts with optional filters (public)")
    @GetMapping
    public PageResponse<CourtResponse> list(
            @RequestParam(required = false) CourtType type,
            @RequestParam(required = false) BigDecimal minPrice,
            @RequestParam(required = false) BigDecimal maxPrice,
            @ParameterObject @PageableDefault(size = 10, sort = "id") Pageable pageable) {
        return courtService.list(type, minPrice, maxPrice, pageable);
    }

    @Operation(summary = "Create a court (ADMIN)")
    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CourtResponse create(@RequestBody @Valid CourtRequest req) {
        return courtService.create(req);
    }

    @Operation(summary = "Get a court by id (public)")
    @GetMapping("/{id}")
    public CourtResponse getById(@PathVariable Long id) {
        return courtService.getById(id);
    }

    @Operation(summary = "Update a court (ADMIN)")
    @PreAuthorize("hasRole('ADMIN')")
    @PutMapping("/{id}")
    public CourtResponse update(@PathVariable Long id, @Valid @RequestBody CourtRequest req) {
        return courtService.update(id, req);
    }

    @Operation(summary = "Upload or replace a court image: JPEG, PNG or WEBP, max 5MB (ADMIN)")
    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping(value = "/{id}/image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public CourtResponse uploadImage(@PathVariable Long id, @RequestParam("file") MultipartFile file) {
        return courtService.uploadImage(id, file);
    }

    @Operation(summary = "Delete a court (ADMIN)")
    @PreAuthorize("hasRole('ADMIN')")
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long id) {
        courtService.delete(id);
    }

}
