package com.cup.opsagent.executor.restricted;

import java.util.List;

record RestrictedCommandPlan(List<String> argv, boolean privileged) {
    RestrictedCommandPlan {
        argv = List.copyOf(argv);
        if (argv.isEmpty()) {
            throw new IllegalArgumentException("argv must not be empty");
        }
    }
}
