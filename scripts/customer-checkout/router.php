<?php
// Development router for the pinned MIT-licensed mynkdev-21/upi-gateway.
// Keep its API and original simulator intact. Only adapt sandbox browser requests.
use App\Models\Order;
use App\Services\OrderService;
use Illuminate\Http\Request;
use Illuminate\Support\Facades\DB;
use Illuminate\Support\Facades\Route;

$base = realpath(__DIR__.'/../../.local/payment-gateway/upi-gateway');
if (PHP_SAPI !== 'cli-server' || !$base || !in_array($_SERVER['REMOTE_ADDR'], ['127.0.0.1','::1'],true)) {
    http_response_code(403);
    return;
}
$path = parse_url($_SERVER['REQUEST_URI'],PHP_URL_PATH);
if (!preg_match('~^/sandbox/pay/TST[A-Z0-9]{16}(?:/receipt|/progress)?$~D',$path)
    || isset($_GET['simulator'])) {
    if ($path !== '/' && is_file($base.'/public/'.rawurldecode($path))) return false;
    require $base.'/public/index.php';
    return;
}
require $base.'/vendor/autoload.php';
$app = require $base.'/bootstrap/app.php';
$app->booted(function () use ($app) {
    if (!$app->environment('testing') || config('database.default') !== 'sqlite') return;
    view()->getFinder()->prependLocation(__DIR__);
    require_once __DIR__.'/TestReceipt.php';
    Route::middleware(['web','throttle:40,1,jms-progress'])->group(function () {
        Route::get('/sandbox/pay/{order}/progress',function(Order $order) {
            return response()->json(TestReceipt::state($order))->header('Cache-Control','no-store');
        });
        Route::post('/sandbox/pay/{order}/receipt',function(Request $request,Order $order,OrderService $service) {
            $reference = $request->input('reference');
            $result = DB::transaction(function () use ($order,$service,$reference) {
                $locked=Order::whereKey($order->id)->lockForUpdate()->firstOrFail();
                $state=TestReceipt::state($locked);
                if ($state['status'] !== 'pending') return $state;
                if (!is_string($reference) || !preg_match('/^[0-9]{12}$/D',$reference)
                    || !hash_equals(TestReceipt::reference($locked),$reference)) {
                    $locked->increment('utr_attempts');
                    if ($locked->utr_attempts >= Order::MAX_UTR_ATTEMPTS) {
                        $locked=$service->simulateSandbox($locked,'failed');
                    }
                    return TestReceipt::state($locked)+['error'=>'Reference does not match this test order.'];
                }
                $locked->forceFill(['customer_utr'=>$reference,'utr_submitted_at'=>now()])->save();
                // Only the sandbox simulator can record success and create the gateway event.
                return TestReceipt::state($service->simulateSandbox($locked,'success'));
            });
            return response()->json($result)->header('Cache-Control','no-store');
        })->middleware('throttle:10,1,jms-receipt');
    });
});
$app->handleRequest(Request::capture());
