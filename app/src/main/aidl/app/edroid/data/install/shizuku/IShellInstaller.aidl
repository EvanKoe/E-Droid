package app.edroid.data.install.shizuku;

import android.os.ParcelFileDescriptor;

/** Shell-side (uid 2000) installer hosted by a Shizuku user service. */
interface IShellInstaller {

    /** Required by Shizuku: stops the service process. Transaction code is fixed by the Shizuku contract. */
    void destroy() = 16777114;

    /** Starts `pm` with [pmArgs] and returns the write end of the pipe feeding its stdin. */
    ParcelFileDescriptor begin(in String[] pmArgs) = 1;

    /** Blocks until `pm` exits and returns its combined stdout and stderr. */
    String finish() = 2;
}
