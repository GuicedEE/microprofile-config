package com.guicedee.microprofile.config.test;

import java.lang.management.ManagementFactory;
import java.util.List;

final class ProbeCoverage {
    private ProbeCoverage() {}

    static void addAgent(List<String> command) {
        // Use the same execution data file as Surefire, even when the probe runs in a temporary directory.
        ManagementFactory.getRuntimeMXBean().getInputArguments().stream()
                .filter(argument -> argument.startsWith("-javaagent:") && argument.contains("org.jacoco.agent"))
                .findFirst()
                .ifPresent(command::add);
    }
}
