package com.eduroom.backend.domain;

import com.eduroom.backend.common.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** Gói dịch vụ (FR-BIL-01). */
@Entity
@Table(name = "plans")
public class Plan extends BaseEntity {

    @Column(nullable = false, unique = true, length = 40)
    private String code;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(name = "price_monthly", nullable = false)
    private long priceMonthly;

    @Column(name = "price_yearly")
    private Long priceYearly;

    @Column(nullable = false, length = 10)
    private String currency = "VND";

    @Column(name = "max_students_per_class", nullable = false)
    private int maxStudentsPerClass = 40;

    @Column(name = "max_classes")
    private Integer maxClasses;

    @Column(name = "storage_gb", nullable = false)
    private int storageGb = 5;

    @Column(name = "allow_recording", nullable = false)
    private boolean allowRecording = false;

    @Column(name = "allow_breakout", nullable = false)
    private boolean allowBreakout = false;

    @Column(name = "allow_ai", nullable = false)
    private boolean allowAi = false;

    @Column(name = "allow_livestream", nullable = false)
    private boolean allowLivestream = false;

    @Column(nullable = false)
    private boolean active = true;

    public Plan() {
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public long getPriceMonthly() {
        return priceMonthly;
    }

    public void setPriceMonthly(long priceMonthly) {
        this.priceMonthly = priceMonthly;
    }

    public Long getPriceYearly() {
        return priceYearly;
    }

    public void setPriceYearly(Long priceYearly) {
        this.priceYearly = priceYearly;
    }

    public String getCurrency() {
        return currency;
    }

    public void setCurrency(String currency) {
        this.currency = currency;
    }

    public int getMaxStudentsPerClass() {
        return maxStudentsPerClass;
    }

    public void setMaxStudentsPerClass(int maxStudentsPerClass) {
        this.maxStudentsPerClass = maxStudentsPerClass;
    }

    public Integer getMaxClasses() {
        return maxClasses;
    }

    public void setMaxClasses(Integer maxClasses) {
        this.maxClasses = maxClasses;
    }

    public int getStorageGb() {
        return storageGb;
    }

    public void setStorageGb(int storageGb) {
        this.storageGb = storageGb;
    }

    public boolean isAllowRecording() {
        return allowRecording;
    }

    public void setAllowRecording(boolean allowRecording) {
        this.allowRecording = allowRecording;
    }

    public boolean isAllowBreakout() {
        return allowBreakout;
    }

    public void setAllowBreakout(boolean allowBreakout) {
        this.allowBreakout = allowBreakout;
    }

    public boolean isAllowAi() {
        return allowAi;
    }

    public void setAllowAi(boolean allowAi) {
        this.allowAi = allowAi;
    }

    public boolean isAllowLivestream() {
        return allowLivestream;
    }

    public void setAllowLivestream(boolean allowLivestream) {
        this.allowLivestream = allowLivestream;
    }

    public boolean isActive() {
        return active;
    }

    public void setActive(boolean active) {
        this.active = active;
    }
}
