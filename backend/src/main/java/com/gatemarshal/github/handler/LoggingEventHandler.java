package com.gatemarshal.github.handler;

import org.springframework.stereotype.Component;

import com.gatemarshal.github.dto.CheckRunActionEventDto;
import com.gatemarshal.github.dto.PullRequestCommentEventDto;
import com.gatemarshal.github.dto.PullRequestEventDto;

import lombok.extern.slf4j.Slf4j;

/** Placeholder handler that logs what would happen. T18 replaces it with the real drift-check handler. */
@Slf4j
@Component
public class LoggingEventHandler implements GateMarshalEventHandler {

    @Override
    public void onPullRequestUpdated(PullRequestEventDto e) {
        log.info("Would check {}#{} ({}) at {}: \"{}\"",
                e.getRepo().getFullName(), e.getNumber(), e.getAction(), e.getHeadSha(), e.getTitle());
    }

    @Override
    public void onPullRequestMerged(PullRequestEventDto e) {
        log.info("Would record merge of {}#{} ({}) in the ledger",
                e.getRepo().getFullName(), e.getNumber(), e.getMergeCommitSha());
    }

    @Override
    public void onCommand(PullRequestCommentEventDto e) {
        log.info("Command on {}#{} by {}: {}",
                e.getRepo().getFullName(), e.getPullRequestNumber(), e.getCommenter().getLogin(), e.getBody());
    }

    @Override
    public void onCheckRunAction(CheckRunActionEventDto e) {
        log.info("Check run {} action '{}' by {} on {}",
                e.getCheckRunId(), e.getActionIdentifier(), e.getSender().getLogin(), e.getRepo().getFullName());
    }

    @Override
    public void onRecheckRequested(CheckRunActionEventDto e) {
        log.info("Re-check requested by {} for {} at {}",
                e.getSender().getLogin(), e.getRepo().getFullName(), e.getHeadSha());
    }
}
