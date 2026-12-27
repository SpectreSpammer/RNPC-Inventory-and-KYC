package com.rnpc.inventory.dto;

import com.rnpc.inventory.entity.Client;
import com.rnpc.inventory.entity.User;
import com.rnpc.inventory.util.PhoneNumbers;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * One choice in a client picker. Two records may share a name, and a phone number, so the label
 * carries what tells them apart: "name · number · Walk-in client" or "· linked to email", worded as
 * the customer details page words it. Records that would still read the same get the date they were
 * added, then their record number.
 */
public class ClientOption {

    private static final String SEPARATOR = " \u00b7 ";

    private final Long id;
    private final String label;
    private final String name;
    private final String digits;

    private ClientOption(Client client, String label) {
        this.id = client.getClientId();
        this.label = label;
        this.name = name(client);
        this.digits = PhoneNumbers.matchKey(client.getContactNumber());
    }

    public Long getId() {
        return id;
    }

    public String getLabel() {
        return label;
    }

    // What the picker's search box looks through (static/js/client-picker.js): the name and the
    // number's digits, never the rest of the label.
    public String getName() {
        return name;
    }

    public String getDigits() {
        return digits;
    }

    /** By name, so records that share one sit together; then by number and age of record. */
    public static List<ClientOption> listFrom(List<Client> clients) {
        List<Client> sorted = new ArrayList<>(clients);
        sorted.sort(Comparator.comparing((Client c) -> name(c), String.CASE_INSENSITIVE_ORDER)
                .thenComparing(c -> PhoneNumbers.matchKey(c.getContactNumber()))
                .thenComparing(Client::getClientId));

        List<String> labels = sorted.stream().map(ClientOption::label).collect(Collectors.toList());
        SimpleDateFormat day = new SimpleDateFormat("MMM d, yyyy", Locale.ENGLISH);
        tellApart(sorted, labels, c -> c.getCreatedAt() == null ? "" : "added " + day.format(c.getCreatedAt()));
        tellApart(sorted, labels, c -> "record " + c.getClientId());

        List<ClientOption> options = new ArrayList<>();
        for (int i = 0; i < sorted.size(); i++) {
            options.add(new ClientOption(sorted.get(i), labels.get(i)));
        }
        return options;
    }

    /**
     * Whose account it is, where nothing else on the line says: "Walk-in client" without one, else the
     * email. An account with no email is named by its holder and marked, never by its username.
     */
    public static String accountLabel(User user) {
        if (user == null) {
            return "Walk-in client";
        }
        if (hasText(user.getEmail())) {
            return user.getEmail().trim();
        }
        return hasText(user.getFullName())
                ? user.getFullName().trim() + " (no email)" : "an account with no email";
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static String name(Client c) {
        return c.getFullName() == null || c.getFullName().isBlank() ? "Unnamed client" : c.getFullName().trim();
    }

    private static String label(Client c) {
        String linked = c.getUser() == null ? null : "linked to " + accountLabel(c.getUser());
        // A removed customer has no number left (and is only offered to their own kept repair).
        if (c.isArchived()) {
            return name(c) + SEPARATOR + "Archived customer" + (linked == null ? "" : SEPARATOR + linked);
        }
        String number = PhoneNumbers.format(c.getContactNumber());
        return name(c)
                + SEPARATOR + (number == null || number.isBlank() ? "no number" : number)
                + SEPARATOR + (linked == null ? accountLabel(null) : linked);
    }

    // Adds the extra detail to every label that another record currently shares.
    private static void tellApart(List<Client> clients, List<String> labels, Function<Client, String> detail) {
        Map<String, Long> seen = labels.stream()
                .collect(Collectors.groupingBy(Function.identity(), Collectors.counting()));
        for (int i = 0; i < labels.size(); i++) {
            String extra = seen.get(labels.get(i)) > 1 ? detail.apply(clients.get(i)) : "";
            if (!extra.isEmpty()) {
                labels.set(i, labels.get(i) + SEPARATOR + extra);
            }
        }
    }
}
