package com.gatemarshal.github.handler;

import org.springframework.stereotype.Component;

import com.gatemarshal.github.dto.CheckRunActionEventDto;
import com.gatemarshal.github.dto.PullRequestCommentEventDto;
import com.gatemarshal.github.dto.PullRequestEventDto;
import com.gatemarshal.github.dto.CheckRunRequestDto;
import com.gatemarshal.story.StoryIdExtractor;
import com.gatemarshal.story.StoryPolicy;
import com.gatemarshal.story.StoryReferenceDto;

import lombok.extern.slf4j.Slf4j;

/** Placeholder handler that logs what would happen. T18 replaces it with the real drift-check handler. */
@Slf4j
@Component
public class LoggingEventHandler implements GateMarshalEventHandler {

    private final StoryIdExtractor storyIds;
    private final StoryPolicy storyPolicy;

    public LoggingEventHandler(StoryIdExtractor storyIds, StoryPolicy storyPolicy) {
        this.storyIds = storyIds;
        this.storyPolicy = storyPolicy;
    }

    @Override
    public void onPullRequestUpdated(PullRequestEventDto e) {
        log.info("Would check {}#{} ({}) at {}: \"{}\"",
                e.getRepo().getFullName(), e.getNumber(), e.getAction(), e.getHeadSha(), e.getTitle());
        StoryReferenceDto story = storyIds.extract(e);
        if (story.isFound()) {
            log.info("Story {} (from {}){}", story.getStoryKey(), story.getSource().name().toLowerCase(),
                    story.isAmbiguous() ? "; other keys there: " + story.getAllKeys() : "");
        } else {
            CheckRunRequestDto check = storyPolicy.noStoryCheck(e);
            log.info("No story key in title, branch or description: would post a {} '{}' check",
                    check.getConclusion().apiValue(), check.getTitle());
        }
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
