package com.gatemarshal.github.event;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Placeholder handler that logs what would happen. T18 replaces it with the real drift-check handler. */
@Component
public class LoggingEventHandler implements GateMarshalEventHandler {

    private static final Logger log = LoggerFactory.getLogger(LoggingEventHandler.class);

    @Override
    public void onPullRequestUpdated(PullRequestEvent e) {
        log.info("Would check {}#{} ({}) at {}: \"{}\"", e.repo().fullName(), e.number(), e.action(), e.headSha(), e.title());
    }

    @Override
    public void onPullRequestMerged(PullRequestEvent e) {
        log.info("Would record merge of {}#{} ({}) in the ledger", e.repo().fullName(), e.number(), e.mergeCommitSha());
    }

    @Override
    public void onCommand(PullRequestCommentEvent e) {
        log.info("Command on {}#{} by {}: {}", e.repo().fullName(), e.pullRequestNumber(), e.commenter().login(), e.body());
    }

    @Override
    public void onCheckRunAction(CheckRunActionEvent e) {
        log.info("Check run {} action '{}' by {} on {}", e.checkRunId(), e.actionIdentifier(), e.sender().login(), e.repo().fullName());
    }

    @Override
    public void onRecheckRequested(CheckRunActionEvent e) {
        log.info("Re-check requested by {} for {} at {}", e.sender().login(), e.repo().fullName(), e.headSha());
    }
}
