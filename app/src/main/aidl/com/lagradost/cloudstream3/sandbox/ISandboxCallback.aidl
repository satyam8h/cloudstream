package com.lagradost.cloudstream3.sandbox;

/** Streams links and subtitles back while an extension is still searching. */
interface ISandboxCallback {
    void onLink(String json);
    void onSubtitle(String json);
}
