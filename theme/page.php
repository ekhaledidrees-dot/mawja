<?php
get_header();
the_post();
$m    = mawja_meta();
$slug = isset( $m['slug'] ) ? $m['slug'] : '';
$raw  = apply_filters( 'the_content', get_the_content() );
if ( 'home' === $slug ) {
	echo $raw; // phpcs:ignore WordPress.Security.EscapeOutput -- محتوى الموقع نفسه.
	get_footer();
	return;
}
list( $html ) = mawja_toc( $raw );
$h1    = isset( $m['h1'] ) ? $m['h1'] : get_the_title();
$sell  = isset( mawja_all_features()[ $slug ] ) || isset( mawja_all_alts()[ $slug ] ) || in_array( $slug, array( 'features', 'compare', 'cards' ), true );
$plain = in_array( $slug, array( 'privacy', 'terms', 'contact', 'changelog' ), true );
$me    = 'about' === $slug ? '<img class="me" src="' . esc_url( mawja_asset( 'owner.webp' ) ) . '" width="360" height="357" alt="' . esc_attr( mawja_t( 'م. خالد ادريس، صاحب تطبيق موجة', 'Khaled Idrees, the maker of Mawja' ) ) . '">' : '';
$pic   = $me || $plain || in_array( $slug, array( 'download', 'support', 'faq', 'troubleshooting' ), true ) ? '' : mawja_cover( mawja_lang() . '-' . $slug, '', true );
?>
<article class="<?php echo ( $pic ? 'has-cover' : ( $me ? 'has-me' : 'plain' ) ) . ( isset( mawja_all_alts()[ $slug ] ) ? ' alt-page' : '' ); ?>">
	<header class="wrap head">
		<div>
			<?php echo mawja_crumbs(); ?>
			<h1><?php echo str_replace( 'Wi-Fi', '<span class="nb">Wi-Fi</span>', esc_html( $h1 ) ); ?></h1>
			<?php if ( ! empty( $m['lead'] ) ) : ?>
			<p class="lead"><?php echo esc_html( $m['lead'] ); ?></p>
			<?php endif; ?>
			<?php if ( $sell ) : ?>
			<p><?php echo mawja_button(); ?></p>
			<?php endif; ?>
		</div>
		<?php echo $pic . $me; ?>
	</header>
	<div class="wrap prose <?php echo 'cards' === $slug ? 'wide' : 'two'; ?>">
		<?php echo mawja_sections( $html ); ?>
		<?php echo mawja_faq( $m ); ?>
	</div>
	<?php echo $sell || 'faq' === $slug ? mawja_endbar() : ''; ?>
	<?php echo mawja_after( $m ); ?>
</article>
<?php
get_footer();
