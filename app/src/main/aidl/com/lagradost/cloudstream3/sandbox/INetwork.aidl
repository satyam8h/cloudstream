package com.lagradost.cloudstream3.sandbox;

import android.os.Bundle;
import com.lagradost.cloudstream3.sandbox.INetworkCallback;

/** Web requests from the sandbox, checked and carried out by the app. */
interface INetwork {
    /**
     * Starts one request and returns at once. The answer (status, headers and the body as a
     * pipe, or an error) comes back through the callback, so no app thread waits on a slow site.
     */
    void execute(String requestId, in Bundle request, INetworkCallback callback);

    /** The extension gave up on this request (its own time limit, or the call was stopped). */
    oneway void cancel(String requestId);
}
