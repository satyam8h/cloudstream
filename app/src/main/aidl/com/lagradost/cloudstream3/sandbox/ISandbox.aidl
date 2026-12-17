package com.lagradost.cloudstream3.sandbox;

import android.os.ParcelFileDescriptor;
import com.lagradost.cloudstream3.sandbox.INetwork;
import com.lagradost.cloudstream3.sandbox.ISandboxCallback;
import com.lagradost.cloudstream3.sandbox.ISandboxHost;

/** Talks to the isolated extension process. Only the app itself can bind to it. */
interface ISandbox {
    /** The only way the sandbox can reach the internet. */
    void setNetwork(INetwork network);

    /** Loads one extension file. Returns JSON: {"apis":[...]} or {"error":"..."} */
    String loadPlugin(String pluginPath, in ParcelFileDescriptor file);

    void unloadPlugin(String pluginPath);

    /** Runs one extension call. The JSON result is written to the returned pipe. */
    ParcelFileDescriptor call(String callId, String apiName, String method, String argsJson, ISandboxCallback callback);

    void cancel(String callId);

    /** App actions the extensions may ask for, such as adding a repository. */
    void setHost(ISandboxHost host);
}
