package org.backend.repository;

import org.backend.model.PatientMedication;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface PatientMedicationRepository extends JpaRepository<PatientMedication, UUID> {

    List<PatientMedication> findByPatientId(UUID patientId);

    void deleteByPatientId(UUID patientId);
}
