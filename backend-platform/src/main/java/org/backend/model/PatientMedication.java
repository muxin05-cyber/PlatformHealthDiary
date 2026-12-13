package org.backend.model;

import jakarta.persistence.*;
import lombok.Data;

import java.util.UUID;

/**
 * users.patient_medications — принимаемые препараты пациента.
 */
@Entity
@Table(name = "patient_medications", schema = "users")
@Data
public class PatientMedication {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "patient_id", nullable = false)
    private UUID patientId;

    @Column(name = "name", nullable = false)
    private String name;

    @Column(name = "dosage")
    private String dosage;

    @Column(name = "frequency")
    private String frequency;
}
