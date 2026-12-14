package com.lagradost.cloudstream3.sandbox;

import android.os.Bundle;
import android.os.ParcelFileDescriptor;

/** Web requests from the sandbox, checked and carried out by the app. */
interface INetwork {
    /** Fills meta with the status and headers (or an error) and returns the body as a pipe. */
    ParcelFileDescriptor execute(in Bundle request, out Bundle meta);
}
