package com.dbhattarai.firm.security;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/**
 * JPA {@link AttributeConverter} transparently encrypting and decrypting String columns
 * using {@link PiiCryptoService}.
 */
@Converter
public class EncryptedStringConverter implements AttributeConverter<String, String> {

    @Override
    public String convertToDatabaseColumn(String attribute) {
        if (attribute == null) {
            return null;
        }
        PiiCryptoService service = PiiCryptoService.getActiveInstance();
        if (service == null) {
            throw new IllegalStateException("PiiCryptoService has not been initialized yet");
        }
        return service.encrypt(attribute);
    }

    @Override
    public String convertToEntityAttribute(String dbData) {
        if (dbData == null) {
            return null;
        }
        PiiCryptoService service = PiiCryptoService.getActiveInstance();
        if (service == null) {
            throw new IllegalStateException("PiiCryptoService has not been initialized yet");
        }
        return service.decrypt(dbData);
    }
}
