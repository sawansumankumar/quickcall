package com.quickcall.service;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class CodeGeneratorTest {
    @Test
    void createsUniqueUnambiguousCodes() {
        CodeGenerator generator = new CodeGenerator();
        Set<String> codes = new HashSet<>();
        for (int i = 0; i < 2_000; i++) {
            String code = generator.nextCode();
            assertThat(generator.isValid(code)).isTrue();
            assertThat(code).doesNotContain("0", "O", "1", "I", "L");
            codes.add(code);
        }
        assertThat(codes).hasSize(2_000);
    }
}
