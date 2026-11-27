package ir.rosavibe.panel;

import android.app.Activity;
import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import ir.myket.billingclient.IabHelper;
import ir.myket.billingclient.util.IabResult;
import ir.myket.billingclient.util.Inventory;
import ir.myket.billingclient.util.Purchase;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

@CapacitorPlugin(name = "MyketBilling")
public class MyketBillingPlugin extends Plugin {

    private IabHelper iabHelper;
    private boolean isSetupDone = false;
    private String currentPublicKey = "";
    private final AtomicBoolean opBusy = new AtomicBoolean(false);
    private final ConcurrentHashMap<String, Purchase> purchaseCache = new ConcurrentHashMap<>();

    @PluginMethod
    public void init(final PluginCall call) {
        final String publicKey = call.getString("publicKey", "").trim();
        if (publicKey.isEmpty()) {
            call.reject("کلید عمومی مایکت تنظیم نشده است.", "NO_KEY");
            return;
        }
        if (iabHelper != null && isSetupDone && publicKey.equals(currentPublicKey)) {
            JSObject ret = new JSObject();
            ret.put("ready", true);
            call.resolve(ret);
            return;
        }

        final Activity act = getActivity();
        if (act == null) {
            call.reject("فعالیت برنامه در دسترس نیست.", "NO_ACTIVITY");
            return;
        }

        act.runOnUiThread(() -> {
            try {
                if (iabHelper != null) {
                    try {
                        iabHelper.dispose();
                    } catch (Exception ignored) {}
                    iabHelper = null;
                    isSetupDone = false;
                }
                currentPublicKey = publicKey;
                iabHelper = new IabHelper(getContext(), publicKey);
                iabHelper.startSetup(new IabHelper.OnIabSetupFinishedListener() {
                    @Override
                    public void onIabSetupFinished(IabResult result) {
                        if (result != null && result.isSuccess()) {
                            isSetupDone = true;
                            JSObject ret = new JSObject();
                            ret.put("ready", true);
                            call.resolve(ret);
                        } else {
                            isSetupDone = false;
                            String msg = result != null ? result.getMessage() : "خطای ناشناخته";
                            call.reject("اتصال به اپلیکیشن مایکت برقرار نشد. مطمئن شوید مایکت نصب و به‌روز است. (" + msg + ")", "SETUP_FAILED");
                        }
                    }
                });
            } catch (Exception e) {
                isSetupDone = false;
                call.reject("خطا در راه‌اندازی پرداخت مایکت: " + e.getMessage(), "INIT_EXCEPTION");
            }
        });
    }

    @PluginMethod
    public void purchase(final PluginCall call) {
        final String sku = call.getString("sku", "").trim();
        final String payload = call.getString("payload", "").trim();

        if (sku.isEmpty()) {
            call.reject("شناسه بسته شارژ نامعتبر است.", "NO_SKU");
            return;
        }
        if (iabHelper == null || !isSetupDone) {
            call.reject("سرویس پرداخت مایکت هنوز آماده نیست.", "NOT_READY");
            return;
        }
        final Activity act = getActivity();
        if (act == null) {
            call.reject("فعالیت برنامه در دسترس نیست.", "NO_ACTIVITY");
            return;
        }
        if (!opBusy.compareAndSet(false, true)) {
            call.reject("درخواست پرداخت دیگری در حال انجام است.", "BUSY");
            return;
        }

        act.runOnUiThread(() -> {
            try {
                iabHelper.launchPurchaseFlow(act, sku, new IabHelper.OnIabPurchaseFinishedListener() {
                    @Override
                    public void onIabPurchaseFinished(IabResult result, Purchase purchase) {
                        opBusy.set(false);
                        if (result == null || result.isFailure() || purchase == null) {
                            int code = result != null ? result.getResponse() : -1;
                            String msg = result != null ? result.getMessage() : "خطای نامشخص";
                            if (code == 1 || code == -1005) {
                                call.reject("پرداخت توسط کاربر لغو شد.", "USER_CANCELED");
                            } else if (code == 7) {
                                call.reject("این بسته قبلاً خریداری شده و در انتظار تایید است.", "ALREADY_OWNED");
                            } else {
                                call.reject("پرداخت انجام نشد: " + msg, "PURCHASE_FAILED");
                            }
                            return;
                        }
                        if (purchase.getToken() != null) {
                            purchaseCache.put(purchase.getToken(), purchase);
                        }
                        call.resolve(purchaseToJS(purchase));
                    }
                }, payload);
            } catch (Exception e) {
                opBusy.set(false);
                call.reject("خطا در باز کردن صفحه پرداخت مایکت: " + e.getMessage(), "LAUNCH_EXCEPTION");
            }
        });
    }

    @PluginMethod
    public void queryPending(final PluginCall call) {
        if (iabHelper == null || !isSetupDone) {
            call.reject("سرویس مایکت آماده نیست.", "NOT_READY");
            return;
        }
        final Activity act = getActivity();
        if (act == null) {
            call.reject("فعالیت برنامه در دسترس نیست.", "NO_ACTIVITY");
            return;
        }
        if (!opBusy.compareAndSet(false, true)) {
            call.reject("درخواست دیگری در حال انجام است.", "BUSY");
            return;
        }

        act.runOnUiThread(() -> {
            try {
                iabHelper.queryInventoryAsync(new IabHelper.QueryInventoryFinishedListener() {
                    @Override
                    public void onQueryInventoryFinished(IabResult result, Inventory inv) {
                        opBusy.set(false);
                        if (result == null || result.isFailure() || inv == null) {
                            String msg = result != null ? result.getMessage() : "خطا در استعلام";
                            call.reject("استعلام خریدهای مایکت ناموفق بود: " + msg, "QUERY_FAILED");
                            return;
                        }
                        JSArray arr = new JSArray();
                        List<Purchase> all = inv.getAllPurchases();
                        if (all != null) {
                            for (Purchase p : all) {
                                if (p != null && p.getToken() != null) {
                                    purchaseCache.put(p.getToken(), p);
                                    arr.put(purchaseToJS(p));
                                }
                            }
                        }
                        JSObject ret = new JSObject();
                        ret.put("purchases", arr);
                        call.resolve(ret);
                    }
                });
            } catch (Exception e) {
                opBusy.set(false);
                call.reject("خطا در بررسی خریدهای معلق: " + e.getMessage(), "QUERY_EXCEPTION");
            }
        });
    }

    @PluginMethod
    public void consume(final PluginCall call) {
        final String token = call.getString("token", "").trim();
        final String sku = call.getString("sku", "").trim();

        if (iabHelper == null || !isSetupDone) {
            call.reject("سرویس مایکت آماده نیست.", "NOT_READY");
            return;
        }
        final Activity act = getActivity();
        if (act == null) {
            call.reject("فعالیت برنامه در دسترس نیست.", "NO_ACTIVITY");
            return;
        }
        if (!opBusy.compareAndSet(false, true)) {
            call.reject("عملیات دیگری در حال انجام است.", "BUSY");
            return;
        }

        final Purchase cached = !token.isEmpty() ? purchaseCache.get(token) : null;
        act.runOnUiThread(() -> {
            if (cached != null) {
                doConsume(cached, call);
            } else {
                try {
                    iabHelper.queryInventoryAsync(new IabHelper.QueryInventoryFinishedListener() {
                        @Override
                        public void onQueryInventoryFinished(IabResult result, Inventory inv) {
                            if (result == null || result.isFailure() || inv == null) {
                                opBusy.set(false);
                                call.reject("خرید برای مصرف پیدا نشد.", "CONSUME_NOT_FOUND");
                                return;
                            }
                            Purchase found = null;
                            List<Purchase> all = inv.getAllPurchases();
                            if (all != null) {
                                for (Purchase p : all) {
                                    if (p == null) continue;
                                    if ((!token.isEmpty() && token.equals(p.getToken()))
                                            || (token.isEmpty() && !sku.isEmpty() && sku.equals(p.getSku()))) {
                                        found = p;
                                        break;
                                    }
                                }
                            }
                            if (found == null) {
                                opBusy.set(false);
                                JSObject ret = new JSObject();
                                ret.put("consumed", true);
                                call.resolve(ret);
                                return;
                            }
                            doConsume(found, call);
                        }
                    });
                } catch (Exception e) {
                    opBusy.set(false);
                    call.reject("خطا در آماده‌سازی مصرف خرید: " + e.getMessage(), "CONSUME_EXCEPTION");
                }
            }
        });
    }

    private void doConsume(final Purchase purchase, final PluginCall call) {
        try {
            iabHelper.consumeAsync(purchase, new IabHelper.OnConsumeFinishedListener() {
                @Override
                public void onConsumeFinished(Purchase p, IabResult result) {
                    opBusy.set(false);
                    if (p != null && p.getToken() != null) {
                        purchaseCache.remove(p.getToken());
                    }
                    if (result != null && result.isSuccess()) {
                        JSObject ret = new JSObject();
                        ret.put("consumed", true);
                        call.resolve(ret);
                    } else {
                        String msg = result != null ? result.getMessage() : "خطای مصرف";
                        call.reject("مصرف بسته ناموفق بود: " + msg, "CONSUME_FAILED");
                    }
                }
            });
        } catch (Exception e) {
            opBusy.set(false);
            call.reject("خطا در مصرف خرید: " + e.getMessage(), "CONSUME_EXCEPTION");
        }
    }

    private JSObject purchaseToJS(Purchase p) {
        JSObject o = new JSObject();
        o.put("sku", p.getSku() != null ? p.getSku() : "");
        o.put("token", p.getToken() != null ? p.getToken() : "");
        o.put("orderId", p.getOrderId() != null ? p.getOrderId() : "");
        o.put("developerPayload", p.getDeveloperPayload() != null ? p.getDeveloperPayload() : "");
        o.put("purchaseState", p.getPurchaseState());
        o.put("purchaseTime", p.getPurchaseTime());
        return o;
    }

    @Override
    protected void handleOnDestroy() {
        super.handleOnDestroy();
        if (iabHelper != null) {
            try {
                iabHelper.dispose();
            } catch (Exception ignored) {}
            iabHelper = null;
            isSetupDone = false;
        }
    }
}
