package com.example.courtbooking.auth.dto;

import com.example.courtbooking.security.UserPrincipal;

public record UserResponse(Long id, String email, String role) {

    public static UserResponse from(UserPrincipal p) {
        return new UserResponse(p.id(), p.email(), p.role());
    }
}
