package org.backend.model;

import jakarta.persistence.*;
import lombok.Data;

import java.util.UUID;

/**
 * users.patient_diseases — хронические заболевания пациента.
 */
@Entity
@Table(name = "patient_diseases", schema = "users")
@Data
public class PatientDisease {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "patient_id", nullable = false)
    private UUID patientId;

    @Column(name = "disease", nullable = false)
    private String disease;
}
