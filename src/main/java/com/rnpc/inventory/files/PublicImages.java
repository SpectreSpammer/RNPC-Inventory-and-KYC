package com.rnpc.inventory.files;

import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Set;

/**
 * Which files under public/images/ anyone may load from /images/ (batch S1).
 *
 * Every kind of upload shares that one folder and the file name does not say which kind it is, so
 * this is an allow-list: a name is public only if a parts record uses it, or it is one of the shop's
 * own files. A name that any client, repair, order or appointment uses is never public. Anything
 * else, including a leftover file no record points at, is refused.
 */
@Service
public class PublicImages {

    /**
     * The shop's own pictures that no record refers to: the payment QR code. Every file here is treated
     * as a payment code, which StoredFiles swaps for a placeholder unless payments are live.
     */
    static final Set<String> SHOP_FILES = Set.of("maribank-qr.png");

    static boolean isPaymentCode(String name) {
        return name != null && SHOP_FILES.stream().anyMatch(name::equalsIgnoreCase);
    }

    /** Catalogue photos. A new parts category must be added here or its photos will not load. */
    static final List<String> PART_QUERIES = List.of(
            "select count(p) from CpuParts p where p.imageFileName = :name",
            "select count(p) from GpuParts p where p.imageFileName = :name",
            "select count(p) from MotherboardParts p where p.imageFileName = :name",
            "select count(p) from RamParts p where p.imageFileName = :name",
            "select count(p) from StorageParts p where p.imageFileName = :name",
            "select count(p) from PsuParts p where p.imageFileName = :name",
            "select count(p) from CaseParts p where p.imageFileName = :name",
            "select count(p) from CoolerParts p where p.imageFileName = :name",
            "select count(p) from LaptopParts p where p.imageFileName = :name",
            "select count(p) from CellphoneParts p where p.imageFileName = :name");

    /** Private uploads: client photos and IDs, repair photos, order and appointment receipts. */
    static final List<String> PRIVATE_QUERIES = List.of(
            "select count(c) from Client c where c.imageFileName = :name",
            "select count(r) from RepairRecord r where r.imageFileName = :name",
            "select count(o) from Order o where o.receiptFileName = :name",
            "select count(a) from Appointment a where a.receiptFileName = :name");

    private final EntityManager entityManager;

    public PublicImages(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    public boolean isPublic(String name) {
        if (name == null || name.isBlank() || anyUses(PRIVATE_QUERIES, name)) {
            return false;
        }
        return SHOP_FILES.contains(name) || anyUses(PART_QUERIES, name);
    }

    private boolean anyUses(List<String> queries, String name) {
        for (String query : queries) {
            Long count = entityManager.createQuery(query, Long.class).setParameter("name", name).getSingleResult();
            if (count != null && count > 0) {
                return true;
            }
        }
        return false;
    }
}
