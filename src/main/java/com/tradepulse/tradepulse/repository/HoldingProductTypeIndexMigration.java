package com.tradepulse.tradepulse.repository;

import com.tradepulse.tradepulse.model.Holding;
import com.tradepulse.tradepulse.model.ProductType;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.IndexOperations;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

@Component
public class HoldingProductTypeIndexMigration implements ApplicationRunner {

    private final MongoTemplate mongoTemplate;

    public HoldingProductTypeIndexMigration(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    @Override
    public void run(ApplicationArguments args) {
        IndexOperations indexOperations = mongoTemplate.indexOps(Holding.class);
        boolean legacyIndexExists = indexOperations.getIndexInfo().stream()
                .anyMatch(index -> "user_symbol_unique".equals(index.getName()));
        if (legacyIndexExists) {
            indexOperations.dropIndex("user_symbol_unique");
        }

        mongoTemplate.updateMulti(
                Query.query(Criteria.where("productType").exists(false)),
                new Update().set("productType", ProductType.DELIVERY.name()),
                Holding.class);
    }
}
