package com.boarshead.live.kernel.module;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ModuleWriteRuleTest {

    @Test
    void moduleTables_acceptInsertUpdateDelete() {
        assertDoesNotThrow(() -> KernelModuleContext.checkWrite("INSERT INTO m_box(id) VALUES (?)"));
        assertDoesNotThrow(() -> KernelModuleContext.checkWrite("UPDATE m_pallet SET closed_at = ? WHERE id = ?"));
        assertDoesNotThrow(() -> KernelModuleContext.checkWrite("UPDATE OR IGNORE m_pallet SET closed_at = ?"));
        assertDoesNotThrow(() -> KernelModuleContext.checkWrite("DELETE FROM m_box WHERE id = ?"));
    }

    @Test
    void otherTables_areRefused() {
        assertThrows(IllegalArgumentException.class, () -> KernelModuleContext.checkWrite("UPDATE synced_items SET json = ?"));
        assertThrows(IllegalArgumentException.class, () -> KernelModuleContext.checkWrite("UPDATE kernel_outbox SET sent_at = ?"));
        assertThrows(IllegalArgumentException.class,
                () -> KernelModuleContext.checkWrite("DELETE FROM m_box; DELETE FROM kernel_state"));
    }
}
