package com.cup.opsagent.api;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PageParametersTest {

    @Test
    void computesBoundedOffset() {
        assertThat(new PageParameters(3, 25).offset()).isEqualTo(75);
    }

    @Test
    void rejectsNegativeOversizedAndOverflowingPages() {
        assertThatThrownBy(() -> new PageParameters(-1, 25)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PageParameters(0, 201)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PageParameters(Integer.MAX_VALUE, 200).offset())
                .isInstanceOf(IllegalArgumentException.class);
    }
}
