package com.wince.loancore.application.infrastructure;

import com.wince.loancore.application.domain.ApplicationDocument;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

/** Métadonnées des documents joints aux demandes. */
@Repository
public interface ApplicationDocumentRepository extends JpaRepository<ApplicationDocument, UUID> {

    List<ApplicationDocument> findByApplicationIdOrderByUploadedAtAsc(UUID applicationId);
}
