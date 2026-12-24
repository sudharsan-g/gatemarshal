package com.gatemarshal.github.handler;

import com.gatemarshal.github.dto.CheckRunActionEventDto;
import com.gatemarshal.github.dto.PullRequestCommentEventDto;
import com.gatemarshal.github.dto.PullRequestEventDto;

/**
 * What GateMarshal does with each kind of webhook. The dispatcher decides which method to call;
 * implementations do the work (drift check T18, approvals T23, ledger T26).
 */
public interface GateMarshalEventHandler {

    /** PR opened, reopened, new commits pushed, marked ready, or title/description edited: (re)check it. */
    void onPullRequestUpdated(PullRequestEventDto event);

    /** PR merged into its base branch: record the story in the ledger. */
    void onPullRequestMerged(PullRequestEventDto event);

    /** A human posted a {@code /gatemarshal ...} command on a PR. */
    void onCommand(PullRequestCommentEventDto event);

    /** A button on a GateMarshal check run was clicked. */
    void onCheckRunAction(CheckRunActionEventDto event);

    /** Someone clicked "Re-run" on a GateMarshal check. */
    void onRecheckRequested(CheckRunActionEventDto event);
}
