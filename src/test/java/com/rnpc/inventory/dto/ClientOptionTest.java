package com.rnpc.inventory.dto;

import com.rnpc.inventory.entity.Client;
import com.rnpc.inventory.entity.User;
import org.junit.jupiter.api.Test;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** What a client picker shows for each record: enough to tell two apart, and no more. */
class ClientOptionTest {

    private static Client client(long id, String name, String number, String accountEmail) {
        Client c = new Client();
        c.setClientId(id);
        c.setFullName(name);
        c.setContactNumber(number);
        if (accountEmail != null) {
            User u = new User();
            u.setUsername(accountEmail);
            u.setEmail(accountEmail);
            c.setUser(u);
        }
        return c;
    }

    private static List<String> labels(Client... clients) {
        return ClientOption.listFrom(List.of(clients)).stream().map(ClientOption::getLabel).toList();
    }

    @Test
    void eachRecordShowsItsNameNumberAndWhetherItIsLinked() {
        assertEquals(List.of(
                        "nami san · 0917 111 2222 · linked to nami@example.com",
                        "Robin · no number · Walk-in client",
                        "Unnamed client · 0917 333 4444 · Walk-in client"),
                labels(client(1, "Robin", null, null),
                        client(2, "nami san", "09171112222", "nami@example.com"),
                        client(3, " ", "0917 333 4444", null)));
    }

    @Test
    void recordsSharingANameSitTogetherAndNeedNothingExtraWhenTheyAlreadyDiffer() {
        List<ClientOption> options = ClientOption.listFrom(List.of(
                client(9, "Zoro", "0917 000 0000", null),
                client(8, "nami san", "0917 999 9999", null),
                client(4, "Nami San", "0917 111 2222", null),
                client(5, "nami san", "0917 111 2222", "nami@example.com")));

        assertEquals(List.of(4L, 5L, 8L, 9L), options.stream().map(ClientOption::getId).toList());
        assertEquals("nami san · 0917 111 2222 · linked to nami@example.com", options.get(1).getLabel());
    }

    @Test
    void identicalRecordsGetTheDateTheyWereAddedAndThenTheRecordNumber() throws Exception {
        SimpleDateFormat iso = new SimpleDateFormat("yyyy-MM-dd");
        Client older = client(3, "nami san", "0917 111 2222", null);
        older.setCreatedAt(iso.parse("2026-09-18"));
        Client newer = client(7, "nami san", "0917 111 2222", null);
        newer.setCreatedAt(iso.parse("2026-12-20"));

        assertEquals(List.of(
                "nami san · 0917 111 2222 · Walk-in client · added Sep 18, 2026",
                "nami san · 0917 111 2222 · Walk-in client · added Dec 20, 2026"), labels(newer, older));

        // Same day, or no date on file: only the record number is left to separate them.
        newer.setCreatedAt(older.getCreatedAt());
        assertEquals(List.of(
                "nami san · 0917 111 2222 · Walk-in client · added Sep 18, 2026 · record 3",
                "nami san · 0917 111 2222 · Walk-in client · added Sep 18, 2026 · record 7"), labels(older, newer));
        older.setCreatedAt(null);
        newer.setCreatedAt(null);
        assertEquals(List.of(
                "nami san · 0917 111 2222 · Walk-in client · record 3",
                "nami san · 0917 111 2222 · Walk-in client · record 7"), labels(older, newer));
    }

    @Test
    void theFilterSearchesTheNameAndTheNumbersDigitsOnly() {
        ClientOption option = ClientOption.listFrom(List.of(
                client(1, " nami san ", "+63 917 111 2222", "nami@example.com"))).get(0);

        assertEquals("nami san", option.getName());
        assertEquals("09171112222", option.getDigits());
        assertEquals("", ClientOption.listFrom(List.of(client(2, "Robin", null, null))).get(0).getDigits());
    }

    // A legacy account with no email: its holder's name, never its username.
    @Test
    void anAccountWithNoEmailIsNeverNamedByItsUsername() {
        User legacy = new User();
        legacy.setUsername("nand159");
        legacy.setFullName("Nand Test");

        assertEquals("Nand Test (no email)", ClientOption.accountLabel(legacy));
        legacy.setFullName(" ");
        assertEquals("an account with no email", ClientOption.accountLabel(legacy));

        Client record = client(1, "nami san", "0917 111 2222", null);
        record.setUser(legacy);
        assertEquals(List.of("nami san · 0917 111 2222 · linked to an account with no email"), labels(record));
    }

    @Test
    void anArchivedCustomerSaysSo() {
        Client removed = client(2, "robin", null, null);
        removed.setArchivedAt(new Date());
        Client removedWithAccount = client(3, "usopp", null, "usopp@example.com");
        removedWithAccount.setArchivedAt(new Date());

        assertEquals(List.of("robin · Archived customer", "usopp · Archived customer · linked to usopp@example.com"),
                labels(removed, removedWithAccount));
    }
}
