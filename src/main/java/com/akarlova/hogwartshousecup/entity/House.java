package com.akarlova.hogwartshousecup.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "houses")
public class House {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16, updatable = false)
    private HouseCode code;

    @Column(nullable = false, length = 64)
    private String name;

    @Column(nullable = false, length = 100)
    private String founder;

    @Column(nullable = false, length = 160)
    private String motto;

    @Column(nullable = false, length = 1000)
    private String description;

    @Column(name = "primary_color", nullable = false, length = 7)
    private String primaryColor;

    @Column(name = "secondary_color", nullable = false, length = 7)
    private String secondaryColor;

    @Column(name = "crest_image", length = 255)
    private String crestImage;

    @Column(name = "banner_image", length = 255)
    private String bannerImage;

    @Column(name = "gemstone_image", length = 255)
    private String gemstoneImage;

    @Column(name = "gemstone_name", nullable = false, length = 64)
    private String gemstoneName;

    protected House() {
    }

    public House(HouseCode code, String name, String founder, String motto,
                 String description, String primaryColor, String secondaryColor,
                 String crestImage, String bannerImage, String gemstoneImage, String gemstoneName) {
        this.code = code;
        updateMetadata(name, founder, motto, description, primaryColor, secondaryColor,
                crestImage, bannerImage, gemstoneImage, gemstoneName);
    }

    public void updateMetadata(String name, String founder, String motto, String description,
                               String primaryColor, String secondaryColor, String crestImage,
                               String bannerImage, String gemstoneImage, String gemstoneName) {
        this.name = name;
        this.founder = founder;
        this.motto = motto;
        this.description = description;
        this.primaryColor = primaryColor;
        this.secondaryColor = secondaryColor;
        this.crestImage = crestImage;
        this.bannerImage = bannerImage;
        this.gemstoneImage = gemstoneImage;
        this.gemstoneName = gemstoneName;
    }

    public Long getId() {
        return id;
    }

    public HouseCode getCode() {
        return code;
    }

    public String getName() {
        return name;
    }

    public String getFounder() {
        return founder;
    }

    public String getMotto() {
        return motto;
    }

    public String getDescription() {
        return description;
    }

    public String getPrimaryColor() {
        return primaryColor;
    }

    public String getSecondaryColor() {
        return secondaryColor;
    }

    public String getCrestImage() {
        return crestImage;
    }

    public String getBannerImage() {
        return bannerImage;
    }

    public String getGemstoneImage() {
        return gemstoneImage;
    }

    public String getGemstoneName() {
        return gemstoneName;
    }
}
