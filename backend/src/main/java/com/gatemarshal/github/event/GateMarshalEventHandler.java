package com.gatemarshal.github.event;

/**
 * What GateMarshal does with each kind of webhook. The dispatcher decides which method to call;
 * implementations do the work (drift check T18, approvals T23, ledger T26).
 */
public interface GateMarshalEventHandler {

    /** PR opened, reopened, new commits pushed, marked ready, or title/description edited: (re)check it. */
    void onPullRequestUpdated(PullRequestEvent event);

    /** PR merged into its base branch: record the story in the ledger. */
    void onPullRequestMerged(PullRequestEvent event);

    /** A human posted a {@code /gatemarshal ...} command on a PR. */
    void onCommand(PullRequestCommentEvent event);

    /** A button on a GateMarshal check run was clicked. */
    void onCheckRunAction(CheckRunActionEvent event);

    /** Someone clicked "Re-run" on a GateMarshal check. */
    void onRecheckRequested(CheckRunActionEvent event);
}
