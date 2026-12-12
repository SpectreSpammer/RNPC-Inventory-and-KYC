package com.rnpc.inventory.dto;

import java.util.ArrayList;
import java.util.List;

/**
 * What removing a customer does (customers batch D1), decided in Java like the other view models:
 * how many records are kept as sales, how many are deleted, whether the client row is deleted or
 * archived, and the sentence the confirmation shows. The Customers list serializes a map of these
 * into DELETE_INFO and the details page prints one, so both say exactly the same thing.
 *
 * "Records" are repairs (shown as job orders), orders and appointments. A client with at least one
 * kept record is archived; one with none is deleted outright.
 */
public class ClientDeleteSummary {

    private final boolean archive;
    private final int keptRepairs;
    private final int keptOrders;
    private final int keptAppointments;
    private final int deletedRepairs;
    private final int deletedOrders;
    private final int deletedAppointments;
    private final String message;

    public ClientDeleteSummary(String clientName, boolean linkedAccount,
                               int keptRepairs, int keptOrders, int keptAppointments,
                               int deletedRepairs, int deletedOrders, int deletedAppointments) {
        this.keptRepairs = keptRepairs;
        this.keptOrders = keptOrders;
        this.keptAppointments = keptAppointments;
        this.deletedRepairs = deletedRepairs;
        this.deletedOrders = deletedOrders;
        this.deletedAppointments = deletedAppointments;
        this.archive = keptRepairs + keptOrders + keptAppointments > 0;
        this.message = buildMessage(clientName, linkedAccount);
    }

    private String buildMessage(String clientName, boolean linkedAccount) {
        String name = clientName == null || clientName.isBlank() ? "this customer" : clientName.trim();
        String deleted = join(parts(deletedRepairs, "job order", deletedOrders, "order",
                deletedAppointments, "appointment"));
        StringBuilder out = new StringBuilder();
        if (archive) {
            if (!deleted.isEmpty()) {
                out.append("This deletes ").append(deleted).append(". ");
            }
            int kept = keptCount();
            out.append(join(parts(keptRepairs, "job order", keptOrders, "order", keptAppointments, "appointment")))
                    .append(kept == 1 ? " is a sale and will be kept under the name "
                            : " are sales and will be kept under the name ")
                    .append(name)
                    .append(". Their contact details and photo ID will be removed.");
            if (linkedAccount) {
                out.append(" Their sign-in account stays, and they can still see their past purchases.");
            }
        } else {
            out.append("This deletes the customer");
            if (!deleted.isEmpty()) {
                out.append(" and ").append(deleted);
            }
            out.append(".");
            if (linkedAccount) {
                out.append(" Their sign-in account stays.");
            }
        }
        return out.toString();
    }

    private static List<String> parts(int a, String aNoun, int b, String bNoun, int c, String cNoun) {
        List<String> out = new ArrayList<>();
        add(out, a, aNoun);
        add(out, b, bNoun);
        add(out, c, cNoun);
        return out;
    }

    private static void add(List<String> out, int count, String noun) {
        if (count > 0) {
            out.add(count + " " + noun + (count == 1 ? "" : "s"));
        }
    }

    /** "a", "a and b", "a, b and c". */
    private static String join(List<String> items) {
        if (items.isEmpty()) {
            return "";
        }
        if (items.size() == 1) {
            return items.get(0);
        }
        return String.join(", ", items.subList(0, items.size() - 1)) + " and " + items.get(items.size() - 1);
    }

    /** Sale records kept: repairs, orders and appointments. */
    public int keptCount() {
        return keptRepairs + keptOrders + keptAppointments;
    }

    public boolean isArchive() { return archive; }
    public int getKeptRepairs() { return keptRepairs; }
    public int getKeptOrders() { return keptOrders; }
    public int getKeptAppointments() { return keptAppointments; }
    public int getDeletedRepairs() { return deletedRepairs; }
    public int getDeletedOrders() { return deletedOrders; }
    public int getDeletedAppointments() { return deletedAppointments; }
    public String getMessage() { return message; }
}
