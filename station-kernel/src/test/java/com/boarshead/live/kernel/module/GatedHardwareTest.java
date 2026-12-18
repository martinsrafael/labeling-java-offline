package com.boarshead.live.kernel.module;

import com.boarshead.live.api.Hardware;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

class GatedHardwareTest {

    // A default method left out here hands the module the default value instead of the station's setting.
    @Test
    void modulesSeeEveryHardwareSettingOfTheStation() throws Exception {
        Class<?> gated = Class.forName(KernelModuleContext.class.getName() + "$GatedHardware");
        for (Method m : Hardware.class.getMethods()) {
            assertDoesNotThrow(() -> gated.getDeclaredMethod(m.getName(), m.getParameterTypes()),
                    "GatedHardware does not pass on " + m.getName());
        }
    }
}
