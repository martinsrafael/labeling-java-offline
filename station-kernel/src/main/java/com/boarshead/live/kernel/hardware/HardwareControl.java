package com.boarshead.live.kernel.hardware;

import com.boarshead.live.api.PrinterState;
import com.boarshead.live.api.ScaleReading;
import com.boarshead.live.kernel.state.SerialSettings;

import java.time.Instant;
import java.util.List;

public interface HardwareControl {

    HardwareControl NONE = new HardwareControl() {
        @Override
        public List<PortChoice> ports() {
            return List.of();
        }

        @Override
        public void apply(SerialSettings scale, SerialSettings printer) {
        }
    };

    List<PortChoice> ports();

    void apply(SerialSettings scale, SerialSettings printer);

    default ScaleReading scale() {
        return new ScaleReading("", "", false, "unknown", Instant.now());
    }

    default PrinterState printer() {
        return new PrinterState("unknown", "");
    }
}
