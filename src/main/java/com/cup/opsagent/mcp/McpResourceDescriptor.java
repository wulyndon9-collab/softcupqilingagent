package com.cup.opsagent.mcp;

public record McpResourceDescriptor(
        String uri,
        String name,
        String title,
        String description
) {
}
