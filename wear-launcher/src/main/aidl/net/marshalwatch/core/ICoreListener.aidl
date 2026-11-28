package net.marshalwatch.core;

oneway interface ICoreListener {
    void onSnapshot(in byte[] snapshot);
    void onEvent(in byte[] uiEvent);
}
