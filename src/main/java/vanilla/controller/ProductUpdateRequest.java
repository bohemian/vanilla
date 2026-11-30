package vanilla.controller;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/** Request body for PUT /products/{code}. Code is supplied via the path, not the body. */
public record ProductUpdateRequest(
    @NotBlank @Size(max = 255) String name, @PositiveOrZero int priceCents) {}
