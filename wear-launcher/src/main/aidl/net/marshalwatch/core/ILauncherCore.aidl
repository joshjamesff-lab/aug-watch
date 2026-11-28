// UI process <-> :svc. Payloads are protobuf (net.marshalwatch.cot.ProtoCodec). architecture §4.3
package net.marshalwatch.core;

import net.marshalwatch.core.ICoreListener;

interface ILauncherCore {
    byte[] snapshot();
    void register(ICoreListener l);
    void unregister(ICoreListener l);
    oneway void command(in byte[] uiCommand);
}
