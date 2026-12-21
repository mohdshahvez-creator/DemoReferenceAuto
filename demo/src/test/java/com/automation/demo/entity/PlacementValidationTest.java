package com.automation.demo.entity;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlacementValidationTest {

    private static Validator validator;

    @BeforeAll
    static void setUp() {
        validator = Validation.buildDefaultValidatorFactory().getValidator();
    }

    @Test
    void validPlacementPassesValidation() {
        Placement p = Placement.builder()
                .placementName("202-A1")
                .classCode("202")
                .rowLetter("A")
                .slotNumber((short) 1)
                .build();

        Set<ConstraintViolation<Placement>> violations = validator.validate(p);
        assertTrue(violations.isEmpty());
    }

    @Test
    void invalidRowLetterFailsValidation() {
        Placement p = Placement.builder()
                .placementName("202-F1")
                .classCode("202")
                .rowLetter("F")
                .slotNumber((short) 1)
                .build();

        Set<ConstraintViolation<Placement>> violations = validator.validate(p);
        assertFalse(violations.isEmpty());
    }

    @Test
    void invalidSlotNumberFailsValidation() {
        Placement p = Placement.builder()
                .placementName("202-A6")
                .classCode("202")
                .rowLetter("A")
                .slotNumber((short) 6)
                .build();

        Set<ConstraintViolation<Placement>> violations = validator.validate(p);
        assertFalse(violations.isEmpty());
    }
}
