package net.noah.absent.client.category;

public enum Category {

    General,
    Farming(
            "General",
            "Setup"
    ),
    Mining(
            "General",
            "Tuning"
    ),
    Fishing;

    private final String[] subCategories;

    Category(String... subCategories) {
        this.subCategories = subCategories;
    }

    public String[] getSubCategories() { return subCategories; }
    public boolean  hasSubCategories() { return subCategories.length > 0; }
}