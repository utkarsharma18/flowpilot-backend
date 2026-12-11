package com.flowpilot.flowpilot_backend.execution;

import java.io.IOException;
import java.nio.ByteBuffer;

/** Optional scanner adapter. An unavailable scanner must throw rather than approve the content. */
public interface AttachmentScanner {
    boolean isClean(ByteBuffer content) throws IOException;
}
