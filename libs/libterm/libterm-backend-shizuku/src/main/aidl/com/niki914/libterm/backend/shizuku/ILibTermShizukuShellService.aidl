package com.niki914.libterm.backend.shizuku;

import com.niki914.libterm.backend.shizuku.ILibTermShizukuShellCallback;

interface ILibTermShizukuShellService {
    long openSession(String cwd, ILibTermShizukuShellCallback callback) = 1;
    void write(long sessionId, in byte[] data) = 2;
    void close(long sessionId) = 3;
    // Reserved by Shizuku: the server calls this when the user service is removed.
    void destroy() = 16777114;
}
