package com.rnpc.inventory.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The PC build a signed-in person has in progress: one row per account, holding only part ids.
 * Names and prices are read from the catalog when it is shown. An emptied draft keeps its row, so
 * that its version keeps counting up.
 */
@Entity
@Table(name = "rnpc_build_drafts")
public class BuildDraft {

    /** The builder's slots, as its selections name them. */
    public static final List<String> SLOTS = List.of(
            "CPU", "GPU", "MOTHERBOARD", "RAM", "STORAGE_SSD", "STORAGE_HDD", "PSU", "CASE", "COOLER");

    @Id
    private Long userId;

    private Integer cpuId;
    private Integer gpuId;
    private Integer motherboardId;
    private Integer ramId;
    private Integer storageSsdId;
    private Integer storageHddId;
    private Integer psuId;
    private Integer caseId;
    private Integer coolerId;

    @Version
    private Long version;

    @Column(nullable = false)
    private LocalDateTime updatedAt;

    protected BuildDraft() {
    }

    public BuildDraft(Long userId) {
        this.userId = userId;
    }

    /** The filled slots only, in the order of SLOTS. */
    public Map<String, Integer> getPicks() {
        Integer[] ids = {cpuId, gpuId, motherboardId, ramId, storageSsdId, storageHddId, psuId, caseId, coolerId};
        Map<String, Integer> picks = new LinkedHashMap<>();
        for (int i = 0; i < ids.length; i++) {
            if (ids[i] != null) picks.put(SLOTS.get(i), ids[i]);
        }
        return picks;
    }

    /** Replaces every slot: one that is not in the map ends up empty. */
    public void setPicks(Map<String, Integer> picks) {
        cpuId = picks.get("CPU");
        gpuId = picks.get("GPU");
        motherboardId = picks.get("MOTHERBOARD");
        ramId = picks.get("RAM");
        storageSsdId = picks.get("STORAGE_SSD");
        storageHddId = picks.get("STORAGE_HDD");
        psuId = picks.get("PSU");
        caseId = picks.get("CASE");
        coolerId = picks.get("COOLER");
    }

    public Long getUserId() { return userId; }

    public Long getVersion() { return version; }

    public void setVersion(Long version) { this.version = version; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }

    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
