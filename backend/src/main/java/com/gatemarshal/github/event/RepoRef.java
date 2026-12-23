package com.gatemarshal.github.event;

/** The repository an event belongs to, plus the App installation that can act on it. */
public record RepoRef(String owner, String name, long installationId) {

    public String fullName() {
        return owner + "/" + name;
    }
}
