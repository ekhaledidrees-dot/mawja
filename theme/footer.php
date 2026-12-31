</main>
<footer class="foot"><div class="wrap">
	<div class="foot-top">
		<a class="brand" href="<?php echo esc_url( mawja_url( 'home' ) ); ?>"><img src="<?php echo esc_url( mawja_asset( 'icon.svg' ) ); ?>" width="44" height="44" alt="" loading="lazy"><?php echo mawja_t( 'موجة', 'Mawja' ); ?></a>
		<p><?php echo mawja_t( 'الهاتف والواي فاي والراوتر من مكان واحد. مجاني، بلا إعلانات ولا حساب.', 'Phone, Wi-Fi and router in one place. Free, no ads, no account.' ); ?></p>
		<p class="links"><?php echo mawja_button( mawja_t( 'تحميل التطبيق', 'Download the app' ), 'small' ); ?> <a class="btn small ghost" href="<?php echo esc_url( mawja_url( 'support' ) ); ?>"><?php echo mawja_name( 'support' ); ?></a></p>
	</div>
	<?php
	$mawja_tools  = array_keys( mawja_features() );
	$mawja_groups = array(
		array( mawja_t( 'الشبكة والسرعة', 'Network and speed' ), array_intersect( array( '4g-only', '5g-only', 'two-sims', 'sim-speed-test', 'quick-check', 'outage-log', 'data-usage' ), $mawja_tools ) ),
		array( mawja_t( 'الواي فاي والبيت', 'Wi-Fi and home' ), array_intersect( array( 'wifi-check', 'room-signal', 'wifi-qr', 'router', 'router-password', 'connected-devices', 'home-quotas', 'block-adult-sites' ), $mawja_tools ) ),
		array( mawja_t( 'المساعدة', 'Help' ), array( 'guide', 'cards', 'features', 'faq', 'troubleshooting', 'compare', 'blog', 'contact' ) ),
		array( mawja_t( 'عن موجة', 'About Mawja' ), array( 'about', 'support', 'open-source', 'verify', 'changelog', 'privacy', 'terms' ) ),
	);
	?>
	<div class="foot-nav">
	<?php foreach ( $mawja_groups as $g ) : ?>
	<nav aria-label="<?php echo esc_attr( $g[0] ); ?>"><p class="foot-h"><?php echo esc_html( $g[0] ); ?></p><ul>
		<?php foreach ( $g[1] as $s ) : ?>
		<li><a href="<?php echo esc_url( mawja_url( $s ) ); ?>"><?php echo esc_html( 'features' === $s ? mawja_t( 'كل الميزات', 'All features' ) : mawja_name( $s ) ); ?></a></li>
		<?php endforeach; ?>
	</ul></nav>
	<?php endforeach; ?>
	</div>
	<p class="dedication"><?php echo mawja_t( 'هذا التطبيق زكاة علمي وعن روح والدتي جهيدة السوادي رحمها الله. اللهم اغفر لها وارحمها.', 'This app is the zakat of my knowledge and for the soul of my mother, Jahida Al-Sawadi, may God have mercy on her. O God, forgive her and have mercy on her.' ); ?></p>
	<div class="foot-end">
		<p>© <?php echo esc_html( gmdate( 'Y' ) ); ?> <?php echo mawja_t( 'خالد ادريس', 'Khaled Idrees' ); ?></p>
		<ul>
			<li><a href="<?php echo esc_url( MAWJA_DALW . mawja_t( '', 'en/' ) ); ?>"><?php echo mawja_t( 'تطبيق دلو', 'Dalw app' ); ?></a></li>
			<li><a href="<?php echo esc_url( mawja_release( 'github' ) ); ?>" rel="noopener"><?php echo mawja_t( 'الكود على GitHub', 'GitHub' ); ?></a></li>
			<li><a href="https://www.facebook.com/khald.adrys.894170" rel="me noopener"><?php echo mawja_t( 'فيسبوك', 'Facebook' ); ?></a></li>
			<li><a href="<?php echo esc_url( MAWJA_OWNER ); ?>" rel="me noopener"><?php echo mawja_t( 'موقع خالد ادريس', 'Khaled’s website' ); ?></a></li>
		</ul>
		<p class="fine"><?php echo mawja_t( 'موجة غير تابع لأي شركة اتصالات أو صانع راوترات، والأسماء لأصحابها.', 'Mawja is not affiliated with any operator or router maker. Names belong to their owners.' ); ?></p>
	</div>
</div></footer>
<?php wp_footer(); ?>
</body>
</html>
