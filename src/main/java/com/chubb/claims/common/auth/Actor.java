package com.chubb.claims.common.auth;

import java.util.UUID;

public record Actor(UUID userId, Role role) {
}
