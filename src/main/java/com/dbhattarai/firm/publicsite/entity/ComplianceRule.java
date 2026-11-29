package com.dbhattarai.firm.publicsite.entity;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Persistent statutory compliance rule stored in the compliance_rules table.
 */
@Entity
@Table(name = "compliance_rules")
public class ComplianceRule {

    @Id
    @Column(name = "id", length = 64, nullable = false)
    private String id;

    @Column(name = "due_day")
    private Integer dueDay;

    @Column(name = "due_month")
    private Integer dueMonth;

    @Column(name = "frequency", length = 30, nullable = false)
    private String frequency;

    @Column(name = "tranches_json", columnDefinition = "TEXT")
    private String tranchesJson;

    @Column(name = "fixed_title", length = 150, nullable = false)
    private String fixedTitle;

    @Column(name = "display_date", length = 100, nullable = false)
    private String displayDate;

    @JsonProperty("desc")
    @Column(name = "description", columnDefinition = "TEXT", nullable = false)
    private String description;

    @Column(name = "penalty", length = 120, nullable = false)
    private String penalty;

    @Column(name = "action_text", length = 60, nullable = false)
    private String actionText;

    @Column(name = "practice_area", length = 60, nullable = false)
    private String practiceArea;

    @Column(name = "icon", length = 60, nullable = false)
    private String icon;

    @Column(name = "sort_order", nullable = false)
    private Integer sortOrder = 0;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public Integer getDueDay() {
        return dueDay;
    }

    public void setDueDay(Integer dueDay) {
        this.dueDay = dueDay;
    }

    public Integer getDueMonth() {
        return dueMonth;
    }

    public void setDueMonth(Integer dueMonth) {
        this.dueMonth = dueMonth;
    }

    public String getFrequency() {
        return frequency;
    }

    public void setFrequency(String frequency) {
        this.frequency = frequency;
    }

    public String getTranchesJson() {
        return tranchesJson;
    }

    public void setTranchesJson(String tranchesJson) {
        this.tranchesJson = tranchesJson;
    }

    public String getFixedTitle() {
        return fixedTitle;
    }

    public void setFixedTitle(String fixedTitle) {
        this.fixedTitle = fixedTitle;
    }

    public String getDisplayDate() {
        return displayDate;
    }

    public void setDisplayDate(String displayDate) {
        this.displayDate = displayDate;
    }

    @JsonProperty("desc")
    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getPenalty() {
        return penalty;
    }

    public void setPenalty(String penalty) {
        this.penalty = penalty;
    }

    public String getActionText() {
        return actionText;
    }

    public void setActionText(String actionText) {
        this.actionText = actionText;
    }

    public String getPracticeArea() {
        return practiceArea;
    }

    public void setPracticeArea(String practiceArea) {
        this.practiceArea = practiceArea;
    }

    public String getIcon() {
        return icon;
    }

    public void setIcon(String icon) {
        this.icon = icon;
    }

    public Integer getSortOrder() {
        return sortOrder;
    }

    public void setSortOrder(Integer sortOrder) {
        this.sortOrder = sortOrder;
    }
}
