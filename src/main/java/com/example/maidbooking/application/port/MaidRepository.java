package com.example.maidbooking.application.port;

import com.example.maidbooking.domain.maid.Maid;
import java.util.List;
import java.util.Optional;

public interface MaidRepository {

    Maid save(Maid maid);

    Optional<Maid> findById(String id);

    List<Maid> findAll();
}
