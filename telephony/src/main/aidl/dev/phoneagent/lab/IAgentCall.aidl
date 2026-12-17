package dev.phoneagent.lab;

interface IAgentCall {
    String preflight() = 1;
    // The authenticated companion must successfully check the exact number via its native TelephonyManager.
    String dial(String number, int seconds, IBinder owner, boolean verifiedNonEmergency) = 2;
    String state() = 3;
    boolean openAudio() = 4;
    byte[] readPcm() = 5;
    int writePcm(in byte[] bytes) = 6;
    void clearOutput() = 7;
    String stop() = 8;
    String diagnostics() = 9;
    void destroy() = 16777114;
}

