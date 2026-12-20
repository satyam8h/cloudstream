package com.lagradost.cloudstream3.sandbox;

import android.os.Bundle;
import android.os.ParcelFileDescriptor;

/** The app's answer to one web request from the sandbox. */
interface INetworkCallback {
    /** meta holds the status and headers, or an error. body is null when there is an error. */
    oneway void onResponse(in Bundle meta, in ParcelFileDescriptor body);
}
