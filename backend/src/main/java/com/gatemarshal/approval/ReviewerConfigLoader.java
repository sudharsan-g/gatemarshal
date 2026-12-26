package com.gatemarshal.approval;

import org.springframework.stereotype.Component;

import com.gatemarshal.github.api.GitHubClient;
import com.gatemarshal.github.dto.RepoRefDto;

import lombok.extern.slf4j.Slf4j;

/**
 * Reads {@code .gatemarshal.yml} from the PR's base branch. The base, not the PR's own branch,
 * so a PR cannot add its author as a reviewer.
 */
@Slf4j
@Component
public class ReviewerConfigLoader {

    private final GitHubClient github;

    public ReviewerConfigLoader(GitHubClient github) {
        this.github = github;
    }

    public ReviewerConfig load(RepoRefDto repo, String baseRef) {
        try {
            ReviewerConfig config = github.getFileContent(repo, ReviewerConfig.FILE, baseRef)
                    .map(ReviewerConfig::parse).orElseGet(ReviewerConfig::none);
            if (config.getProblem() != null) {
                log.warn("{} on {}: {}", ReviewerConfig.FILE, repo.getFullName(), config.getProblem());
            }
            return config;
        } catch (RuntimeException e) {
            log.warn("Could not read {} from {} at {}: {}", ReviewerConfig.FILE, repo.getFullName(), baseRef, e.getMessage());
            return ReviewerConfig.builder().problem(ReviewerConfig.FILE + " could not be read from GitHub").build();
        }
    }
}
