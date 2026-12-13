package org.backend.repository;

import org.backend.model.PatientDisease;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface PatientDiseaseRepository extends JpaRepository<PatientDisease, UUID> {

    List<PatientDisease> findByPatientId(UUID patientId);

    void deleteByPatientId(UUID patientId);
}
