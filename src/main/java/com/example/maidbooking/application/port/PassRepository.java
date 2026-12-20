package com.example.maidbooking.application.port;

import com.example.maidbooking.domain.promo.Pass;
import java.util.List;

/** Passes customers bought; never changed once saved. */
public interface PassRepository {

    /** The customer's passes, newest first. */
    List<Pass> findByCustomer(String customerId);

    Pass save(Pass pass);
}
