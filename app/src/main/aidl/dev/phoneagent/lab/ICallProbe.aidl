package dev.phoneagent.lab;

interface ICallProbe {
    String diagnostics() = 1;
    String status() = 2;
    boolean isRunning() = 3;
    String startMeter(int route, int sampleRate, IBinder owner) = 4;
    String playTone(int route, int sampleRate, IBinder owner) = 5;
    void stop() = 6;
    void destroy() = 16777114;
}
