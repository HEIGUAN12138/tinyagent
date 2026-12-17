package com.nageoffer.ai.tinyagent.agent;

public interface Tool {

    String name();

    String description();

    default String parameters() {
        return "";
    }

    String invoke(String input);
}
