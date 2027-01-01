package com.rnpc.inventory.repository;

import com.rnpc.inventory.entity.BuildDraft;
import org.springframework.data.jpa.repository.JpaRepository;

/** Keyed by the account's user id. */
public interface BuildDraftRepository extends JpaRepository<BuildDraft, Long> {
}
