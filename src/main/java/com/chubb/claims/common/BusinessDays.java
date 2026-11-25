package com.chubb.claims.common;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;

/**
 * Plain weekday counting (Mon-Fri), no public-holiday calendar - the brief doesn't define
 * one per market and inventing six market-specific holiday calendars would be
 * undefendable guesswork for a flat SLA rule.
 */
public final class BusinessDays {

    private BusinessDays() {
    }

    public static Instant plusBusinessDays(Instant start, int businessDays) {
        ZonedDateTime cursor = start.atZone(ZoneOffset.UTC);
        int remaining = businessDays;
        while (remaining > 0) {
            cursor = cursor.plusDays(1);
            if (cursor.getDayOfWeek() != DayOfWeek.SATURDAY && cursor.getDayOfWeek() != DayOfWeek.SUNDAY) {
                remaining--;
            }
        }
        return cursor.toInstant();
    }
}
