package com.example.entity;

/**
 * Lifecycle state of a student account.
 *
 * <ul>
 *   <li>{@code PENDING_CONSENT} — awaiting an optional parent consent link. When
 *       the parent gate is disabled, a valid PIN login may activate the student.</li>
 *   <li>{@code ACTIVE} — eligible to log in; current student self-consent is checked separately.</li>
 *   <li>{@code REVOKED} — consent withdrawn; account frozen.</li>
 * </ul>
 */
public enum StudentStatus {
    PENDING_CONSENT,
    ACTIVE,
    REVOKED
}
