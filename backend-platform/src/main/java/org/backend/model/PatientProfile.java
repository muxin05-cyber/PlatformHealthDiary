package org.backend.model;

import jakarta.persistence.*;
import lombok.Data;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * users.patient_profiles — дополнительный профиль пациента
 * (возраст, место, аллергии, заметки, фото). Имя/фамилия живут
 * в users.users.
 */
@Entity
@Table(name = "patient_profiles", schema = "users")
@Data
public class PatientProfile {

    @Id
    @Column(name = "patient_id")
    private UUID patientId;

    @Column(name = "age")
    private String age;

    @Column(name = "place_of_inhabit")
    private String placeOfInhabit;

    @Column(name = "allergies")
    private String allergies;

    @Column(name = "health_notes")
    private String healthNotes;

    @Column(name = "photo_base64")
    private String photoBase64;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;
}
