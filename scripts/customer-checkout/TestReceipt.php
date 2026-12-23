<?php
use App\Models\Order;
use BaconQrCode\Renderer\Image\SvgImageBackEnd;
use BaconQrCode\Renderer\ImageRenderer;
use BaconQrCode\Renderer\RendererStyle\RendererStyle;
use BaconQrCode\Writer;

final class TestReceipt
{
    // A reproducible demo code, never bank evidence or a real payment address.
    public static function reference(Order $order): string {
        abort_unless($order->environment === Order::SANDBOX,404);
        return str_pad((string)(hexdec(substr(hash('sha256','JMS demo '.$order->order_no),0,12)) % 1000000000000),12,'0',STR_PAD_LEFT);
    }

    public static function qr(Order $order): string {
        $writer=new Writer(new ImageRenderer(new RendererStyle(360,4),new SvgImageBackEnd));
        $payload="JMS Sandbox | No real payment | {$order->order_no} | INR {$order->amount} | Test UTR ".self::reference($order);
        return 'data:image/svg+xml;base64,'.base64_encode($writer->writeString($payload));
    }

    public static function state(Order $order): array {
        abort_unless($order->environment === Order::SANDBOX,404);
        $status=$order->status;
        if ($order->isPending()) {
            if ($order->isPastExpiry()) $status='expired';
            elseif ($order->sandbox_simulated_at) $status='waiting';
        }
        return ['status'=>$status,'attempts'=>max(0,Order::MAX_UTR_ATTEMPTS-$order->utr_attempts),
            'submitted'=>$order->utr_submitted_at?->toIso8601String(),
            'paid'=>$order->paid_at?->toIso8601String(),
            'reference'=>$order->customer_utr ?: $order->utr,
            'remaining'=>max(0,($order->expires_at?->getTimestamp() ?? 0)-time())];
    }
}
