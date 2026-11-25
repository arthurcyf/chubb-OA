package com.chubb.claims.common.auth;

/**
 * Holds the current request's stubbed actor. Set by AuthStubFilter and cleared once the
 * request completes - safe as a ThreadLocal because this is a standard synchronous MVC
 * stack (one thread per request, no reactive/async handoff).
 */
public final class ActorContext {

    private static final ThreadLocal<Actor> CURRENT = new ThreadLocal<>();

    private ActorContext() {
    }

    public static void set(Actor actor) {
        CURRENT.set(actor);
    }

    public static Actor current() {
        Actor actor = CURRENT.get();
        if (actor == null) {
            throw new IllegalStateException("No actor set for this request");
        }
        return actor;
    }

    public static void clear() {
        CURRENT.remove();
    }
}
