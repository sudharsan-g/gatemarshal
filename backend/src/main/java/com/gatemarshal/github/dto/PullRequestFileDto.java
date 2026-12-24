package com.gatemarshal.github.dto;

import lombok.Builder;
import lombok.Value;

/** One file changed by a pull request. {@code patch} is null for binary files and very large diffs. */
@Value
@Builder
public class PullRequestFileDto {

    String filename;
    /** Old path when the file was renamed, else null. */
    String previousFilename;
    /** added, removed, modified, renamed, copied, changed or unchanged. */
    String status;
    int additions;
    int deletions;
    String patch;
}
