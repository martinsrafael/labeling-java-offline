package com.boarshead.live.kernel.module;

import com.boarshead.live.kernel.sync.ModuleManifest;

public record StagedGeneration(Generation generation, KernelModuleContext context, ModuleManifest manifest) {
}
