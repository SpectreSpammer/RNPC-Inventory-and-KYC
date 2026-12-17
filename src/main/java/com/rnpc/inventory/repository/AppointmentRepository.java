package com.rnpc.inventory.repository;

import com.rnpc.inventory.entity.Appointment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;

@Repository
public interface AppointmentRepository extends JpaRepository<Appointment, Long> {
    List<Appointment> findByPreferredDateBetweenOrderByPreferredDateAscPreferredTimeAsc(
            LocalDate start, LocalDate end);

    List<Appointment> findByClient_User_UsernameOrderByPreferredDateDescPreferredTimeDesc(String username);

    /** Bookings in one status on or before a date, for the expiry run (it then checks the exact time). */
    List<Appointment> findByStatusAndPreferredDateLessThanEqual(Appointment.Status status, LocalDate date);

    /** Every appointment of one client, for working out what removing that customer keeps and deletes. */
    List<Appointment> findByClient_ClientId(Long clientId);
}
