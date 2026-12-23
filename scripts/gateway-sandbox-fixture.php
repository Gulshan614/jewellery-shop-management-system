<?php
// Local acceptance-test helper. Never install this in a public web root.
$base = realpath(__DIR__.'/../.local/payment-gateway/upi-gateway');
if (!$base) throw new RuntimeException('Prepare the pinned upstream runtime first.');
require $base.'/vendor/autoload.php';
$app = require $base.'/bootstrap/app.php';
$app->make(Illuminate\Contracts\Console\Kernel::class)->bootstrap();
if (!$app->environment('testing') || config('database.default') !== 'sqlite') {
    throw new RuntimeException('This fixture only runs against the local SQLite acceptance database.');
}
$operation = $argv[1] ?? '';
if ($operation === 'setup') {
    Illuminate\Support\Facades\Artisan::call('migrate', ['--force'=>true]);
    $admin = App\Models\User::firstOrCreate(['email'=>'gateway-admin@example.test'],[
        'name'=>'Local Sandbox Admin', 'password'=>bin2hex(random_bytes(24)), 'role'=>'admin', 'is_active'=>true,
    ]);
    $merchant = App\Models\User::firstOrCreate(['email'=>'jms-sandbox@example.test'],[
        'name'=>'JMS Sandbox', 'password'=>bin2hex(random_bytes(24)), 'role'=>'merchant', 'is_active'=>true,
    ]);
    $credentials=$merchant->regenerateSandboxApiCredentials();
    $secret=$merchant->regenerateSandboxWebhookSecret();
    $private=dirname($base).'/jms-gateway.properties';
    $properties="payment.gateway.enabled=true\npayment.gateway.base-url=http://127.0.0.1:8090\n"
        ."payment.gateway.api-key={$credentials['key']}\npayment.gateway.api-secret={$credentials['secret']}\npayment.gateway.webhook-secret={$secret}\n";
    file_put_contents($private,$properties); chmod($private,0600);
    echo "Local sandbox fixtures prepared; private credentials not printed.\n";
} elseif ($operation === 'simulate') {
    $order=App\Models\Order::where('client_order_id',$argv[2])->where('environment','sandbox')->firstOrFail();
    $outcome=$argv[3] ?? 'success';
    $order=app(App\Services\OrderService::class)->simulateSandbox($order,$outcome);
    $outbox=App\Models\WebhookOutbox::where('order_id',$order->id)->orderByDesc('sequence')->firstOrFail();
    $body=json_encode($outbox->payload,JSON_UNESCAPED_SLASHES);
    $signed=App\Support\WebhookSignature::sign($body,$order->user->getSandboxWebhookSigningSecret());
    // Returned only to local test runner. Never includes the signing secret.
    echo json_encode(['body'=>$body,'signature'=>$signed['header']]);
} else {
    throw new RuntimeException('Expected setup or simulate <client_order_id> <outcome>.');
}
