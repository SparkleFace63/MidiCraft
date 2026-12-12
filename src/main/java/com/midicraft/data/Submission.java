package com.midicraft.data;

import java.util.UUID;

public class Submission {

    public enum Status { PENDING, APPROVED, REJECTED }

    private final UUID   id;
    private final UUID   submitterUuid;
    private final String submitterName;
    private final String suggestedName;
    private final String suggestedAuthor; // display name the submitter wants credited
    private final String sourceUrl;
    private final String filePath;        // path to downloaded .mid in submissions dir
    private final long   submittedAt;
    private Status       status;
    private UUID         reviewedBy;
    private String       reviewNote;

    public Submission(UUID submitterUuid, String submitterName,
                      String suggestedName, String suggestedAuthor,
                      String sourceUrl, String filePath) {
        this(UUID.randomUUID(), submitterUuid, submitterName,
             suggestedName, suggestedAuthor, sourceUrl, filePath,
             System.currentTimeMillis(), Status.PENDING, null, "");
    }

    public Submission(UUID id, UUID submitterUuid, String submitterName,
                      String suggestedName, String suggestedAuthor,
                      String sourceUrl, String filePath, long submittedAt,
                      Status status, UUID reviewedBy, String reviewNote) {
        this.id             = id;
        this.submitterUuid  = submitterUuid;
        this.submitterName  = submitterName;
        this.suggestedName  = suggestedName;
        this.suggestedAuthor = suggestedAuthor;
        this.sourceUrl      = sourceUrl;
        this.filePath       = filePath;
        this.submittedAt    = submittedAt;
        this.status         = status;
        this.reviewedBy     = reviewedBy;
        this.reviewNote     = reviewNote;
    }

    public UUID   getId()              { return id; }
    public UUID   getSubmitterUuid()   { return submitterUuid; }
    public String getSubmitterName()   { return submitterName; }
    public String getSuggestedName()   { return suggestedName; }
    public String getSuggestedAuthor() { return suggestedAuthor; }
    public String getSourceUrl()       { return sourceUrl; }
    public String getFilePath()        { return filePath; }
    public long   getSubmittedAt()     { return submittedAt; }
    public Status getStatus()          { return status; }
    public UUID   getReviewedBy()      { return reviewedBy; }
    public String getReviewNote()      { return reviewNote; }

    public void setStatus(Status s)        { this.status     = s; }
    public void setReviewedBy(UUID uuid)   { this.reviewedBy = uuid; }
    public void setReviewNote(String note) { this.reviewNote = note; }
}
