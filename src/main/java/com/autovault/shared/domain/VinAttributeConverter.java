package com.autovault.shared.domain;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

@Converter(autoApply = true)
public class VinAttributeConverter implements AttributeConverter<Vin, String> {

    @Override
    public String convertToDatabaseColumn(Vin attribute) {
        return attribute == null ? null : attribute.value();
    }

    @Override
    public Vin convertToEntityAttribute(String dbData) {
        return dbData == null ? null : Vin.of(dbData);
    }
}
