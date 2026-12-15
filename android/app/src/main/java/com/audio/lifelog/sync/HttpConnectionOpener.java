package com.audio.lifelog.sync;

import java.io.IOException;

/** Opens one connection for an absolute URL; keeps URL creation out of the transport. */
public interface HttpConnectionOpener {
    HttpConnection open(String url) throws IOException;
}
