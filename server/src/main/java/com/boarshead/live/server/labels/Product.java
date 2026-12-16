package com.boarshead.live.server.labels;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record Product(String epn, String description, String gtin, String inventoryItemStatus, Boolean catchWeightFlag,
               String primaryUom, int shelfLifeDays, Integer caseToPiece, Integer casePerPallet, BigDecimal boxTare,
               BigDecimal target) {
}
