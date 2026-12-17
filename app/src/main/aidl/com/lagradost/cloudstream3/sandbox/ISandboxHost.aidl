package com.lagradost.cloudstream3.sandbox;

/**
 * The few app actions an extension in the sandbox may ask for. Every request is checked by
 * the app before anything happens.
 */
interface ISandboxHost {
    /** An extension wants a repository added (JSON: {"name","url","iconUrl"}) */
    oneway void addRepository(String json);
}
