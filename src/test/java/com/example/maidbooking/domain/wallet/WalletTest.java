package com.example.maidbooking.domain.wallet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.domain.rules.WalletRules;
import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class WalletTest {

    private static final Instant T0 = Instant.parse("2027-01-04T03:30:00Z");

    private static LedgerEntry cash(String amount, String ref, Instant at) {
        BigDecimal value = new BigDecimal(amount);
        return value.signum() > 0
                ? LedgerEntry.credit("acc", Bucket.CASH, EntryType.TOP_UP, value, ref, "", at, null)
                : LedgerEntry.debit("acc", Bucket.CASH, EntryType.PAYMENT, value, ref, "", at);
    }

    private static LedgerEntry bonus(String amount, String ref, Instant at, Instant expires) {
        return LedgerEntry.credit("acc", Bucket.BONUS, EntryType.TOP_UP_BONUS, new BigDecimal(amount), ref, "", at,
                expires);
    }

    private static LedgerEntry spentBonus(String amount, String ref, Instant at) {
        return LedgerEntry.debit("acc", Bucket.BONUS, EntryType.PAYMENT, new BigDecimal(amount), ref, "", at);
    }

    private static Instant day(int n) {
        return T0.plus(Duration.ofDays(n));
    }

    @Test
    void theBalanceIsTheSumOfEntriesNewestFirst() {
        Wallet wallet = Wallet.of("acc", List.of(cash("500", "a", T0), cash("-120", "b", day(1))), day(2));

        assertThat(wallet.cash()).isEqualByComparingTo("380.00");
        assertThat(wallet.bonus()).isEqualByComparingTo("0.00");
        assertThat(wallet.total()).isEqualByComparingTo("380.00");
        assertThat(wallet.entries()).extracting(LedgerEntry::reference).containsExactly("b", "a");
    }

    @Test
    void aSpendMadeInTheSameInstantAsTheCreditStillTakesFromIt() {
        // Listed debit first: the order the store returns entries in must not matter.
        Wallet wallet = Wallet.of("acc", List.of(spentBonus("50", "spend", T0), bonus("50", "gift", T0, day(15))),
                day(1));

        assertThat(wallet.bonus()).isEqualByComparingTo("0.00");
        assertThat(wallet.expired()).isEqualByComparingTo("0.00");
    }

    @Test
    void bonusIsSpentFromTheLotThatExpiresFirstAndTheRestExpires() {
        List<LedgerEntry> entries = List.of(
                bonus("50", "late", T0, day(30)),
                bonus("25", "soon", T0, day(15)),
                spentBonus("30", "pay", day(1)));

        Wallet before = Wallet.of("acc", entries, day(10));
        assertThat(before.bonus()).isEqualByComparingTo("45.00"); // 30 came out of the ₹25 lot first, then 5 of ₹50
        assertThat(before.nextExpiry().amount()).isEqualByComparingTo("45.00"); // the soon lot is empty: next is late
        assertThat(before.nextExpiry().at()).isEqualTo(day(30));

        Wallet after = Wallet.of("acc", entries, day(30));
        assertThat(after.bonus()).isEqualByComparingTo("0.00");
        assertThat(after.expired()).isEqualByComparingTo("45.00");
        assertThat(after.nextExpiry()).isNull();
    }

    @Test
    void expiredBonusCanNotPayForLaterSpending() {
        Wallet wallet = Wallet.of("acc", List.of(bonus("25", "b", T0, day(15)), cash("100", "c", day(20))), day(21));

        assertThat(wallet.bonus()).isEqualByComparingTo("0.00");
        assertThat(wallet.expired()).isEqualByComparingTo("25.00");
        assertThat(wallet.split(new BigDecimal("110.00"), new BigDecimal("110.00"))).isNull();
    }

    @Test
    void aPaymentTakesBonusFirstUpToTheCapThenCash() {
        Wallet wallet = Wallet.of("acc", List.of(cash("400", "c", T0), bonus("100", "b", T0, day(15))), day(1));

        Wallet.Split all = wallet.split(new BigDecimal("469.00"), new BigDecimal("469.00"));
        assertThat(all.bonus()).isEqualByComparingTo("100.00");
        assertThat(all.cash()).isEqualByComparingTo("369.00");

        Wallet.Split capped = wallet.split(new BigDecimal("469.00"), WalletRulesFixture.half().bonusCap(new BigDecimal("469.00")));
        assertThat(capped.bonus()).isEqualByComparingTo("100.00"); // the cap (234.50) is above what bonus holds

        assertThat(wallet.split(new BigDecimal("501.00"), new BigDecimal("501.00"))).isNull();
    }

    @Test
    void entriesAreCheckedWhenMade() {
        assertThatThrownBy(() -> LedgerEntry.credit("acc", Bucket.CASH, EntryType.TOP_UP, BigDecimal.TEN, "r", "", T0,
                day(1))).isInstanceOf(ValidationException.class).hasMessageContaining("Only bonus credits expire");
        assertThatThrownBy(() -> cash("0", "r", T0)).isInstanceOf(ValidationException.class);
    }

    @Test
    void topUpRulesGiveTheBonusFromTheThresholdAndCheckTheAmount() {
        WalletRules rules = WalletRules.standard();

        assertThat(rules.bonusFor(new BigDecimal("500.00"))).isEqualByComparingTo("25.00");
        assertThat(rules.bonusFor(new BigDecimal("249.00"))).isEqualByComparingTo("0.00");
        assertThat(rules.checkTopUp(new BigDecimal("250"))).isEqualByComparingTo("250.00");
        assertThatThrownBy(() -> rules.checkTopUp(new BigDecimal("99"))).hasMessageContaining("₹100 to ₹10000");
        assertThatThrownBy(() -> rules.checkTopUp(new BigDecimal("250.50"))).hasMessageContaining("whole rupees");
        assertThatThrownBy(() -> new WalletRules(List.of(50), 100, 1000, 5, 250, 15, 100, 100, 50, 30))
                .isInstanceOf(ValidationException.class);
    }

    private static final class WalletRulesFixture {
        static WalletRules half() {
            return new WalletRules(List.of(250), 100, 10_000, 5, 250, 15, 50, 100, 50, 30);
        }
    }
}
