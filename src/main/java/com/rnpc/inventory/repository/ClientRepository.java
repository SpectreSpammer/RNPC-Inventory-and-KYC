package com.rnpc.inventory.repository;

import com.rnpc.inventory.entity.Client;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ClientRepository extends JpaRepository<Client, Long> {
    /** Every client that has not been archived, newest first - the Customers list and the pickers. */
    List<Client> findByArchivedAtIsNullOrderByClientIdDesc();

    /** The archived clients, newest archived first - the Customers list's Archived tab. */
    List<Client> findByArchivedAtIsNotNullOrderByArchivedAtDesc();
}
