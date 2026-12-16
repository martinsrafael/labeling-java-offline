package com.boarshead.live.kernel.sync;

import java.nio.file.Path;

@FunctionalInterface
public interface ModuleOffer {

    ModuleOffer NONE = (zip, manifest) -> { };

    void offer(Path zip, ModuleManifest manifest);
}
